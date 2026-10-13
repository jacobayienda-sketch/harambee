// Runs the Worker against a real SQLite database (Node's built-in node:sqlite) shaped like Cloudflare D1.
import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import worker from "../src/worker.js";

function d1() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("../schema.sql", import.meta.url), "utf8"));
  const stmt = (sql, args = []) => ({
    bind: (...a) => stmt(sql, a),
    first: async () => db.prepare(sql).get(...args) ?? null,
    all: async () => ({ results: db.prepare(sql).all(...args) }),
    run: async () => db.prepare(sql).run(...args),
  });
  return {
    prepare: (sql) => stmt(sql),
    batch: async (list) => {
      db.exec("BEGIN");
      try { for (const s of list) await s.run(); db.exec("COMMIT"); } catch (e) { db.exec("ROLLBACK"); throw e; }
    },
  };
}

const env = { DB: d1() };
const call = (method, path, body, key) =>
  worker.fetch(new Request("https://x" + path, {
    method, body: body ? JSON.stringify(body) : undefined,
    headers: { "content-type": "application/json", ...(key ? { authorization: "Bearer " + key } : {}) },
  }), env);

const contribution = (remoteId, amountCents, updatedAt, extra = {}) => ({
  remoteId, amountCents, updatedAt, senderName: "Jane", contributorKey: "k", receivedAt: 1, source: "CASH", status: "COUNTED", ...extra,
});

test("organiser and team member share one Harambee", async () => {
  const created = await (await call("POST", "/api/campaigns", { campaign: { name: "Burial" } })).json();
  assert.match(created.adminKey, /^a_/);
  assert.match(created.teamKey, /^t_/);

  const joined = await call("POST", "/api/join", { id: created.id, key: created.teamKey });
  assert.equal(joined.status, 200);
  assert.equal((await joined.json()).campaign.name, "Burial");
  assert.equal((await call("POST", "/api/join", { id: created.id, key: "t_wrong" })).status, 403);

  // Organiser sends two contributions and the public page.
  const a = await (await call("POST", `/api/campaigns/${created.id}/sync`, {
    cursor: 0, device: "org", campaign: { name: "Burial – updated" },
    contributions: [contribution("mpesa:AAA", 100000, 10), contribution("u1", 50000, 10)],
    publicHtml: "<p>KES 1,500</p>",
  }, created.adminKey)).json();
  assert.equal(a.contributions.length, 2);

  // Team member pulls everything, then adds one and deletes one.
  const b = await (await call("POST", `/api/campaigns/${created.id}/sync`, { cursor: 0, device: "team" }, created.teamKey)).json();
  assert.equal(b.contributions.length, 2);
  assert.equal(b.campaign.name, "Burial – updated");
  const b2 = await (await call("POST", `/api/campaigns/${created.id}/sync`, {
    cursor: b.cursor, device: "team", campaign: { name: "Hijacked" },
    contributions: [contribution("u2", 20000, 11)], deletions: [{ remoteId: "u1", kind: "c" }],
  }, created.teamKey)).json();
  assert.equal(b2.campaign.name, "Burial – updated", "team members cannot rename the Harambee");

  // Organiser sees the new one and the deletion only.
  const a2 = await (await call("POST", `/api/campaigns/${created.id}/sync`, { cursor: a.cursor, device: "org" }, created.adminKey)).json();
  assert.deepEqual(a2.contributions.map((c) => c.remoteId), ["u2"]);
  assert.deepEqual(a2.deletions, [{ remoteId: "u1", kind: "c" }]);

  // An older edit doesn't overwrite a newer one; a deleted record isn't revived by an old copy.
  await call("POST", `/api/campaigns/${created.id}/sync`, { cursor: 0, device: "x", contributions: [contribution("mpesa:AAA", 1, 5), contribution("u1", 1, 12)] }, created.teamKey);
  const all = await (await call("POST", `/api/campaigns/${created.id}/sync`, { cursor: 0, device: "y" }, created.teamKey)).json();
  assert.equal(all.contributions.find((c) => c.remoteId === "mpesa:AAA").amountCents, 100000);

  // Public page: the organiser's HTML, with scripts blocked.
  const page = await call("GET", `/c/${created.publicId}`);
  assert.equal(page.status, 200);
  assert.equal(await page.text(), "<p>KES 1,500</p>");
  assert.match(page.headers.get("content-security-policy"), /default-src 'none'/);

  // Wrong key, unknown routes.
  assert.equal((await call("POST", `/api/campaigns/${created.id}/sync`, { cursor: 0 }, "t_nope")).status, 403);
  assert.equal((await call("GET", "/c/0000000000000000")).status, 404);
});

test("deleted records stay deleted against older copies", async () => {
  const c = await (await call("POST", "/api/campaigns", { campaign: { name: "X" } })).json();
  await call("POST", `/api/campaigns/${c.id}/sync`, { cursor: 0, contributions: [contribution("d1", 1, 100)] }, c.adminKey);
  await call("POST", `/api/campaigns/${c.id}/sync`, { cursor: 0, deletions: [{ remoteId: "d1", kind: "c" }] }, c.adminKey);
  // An old phone re-sends its stale copy (updatedAt 100 < deletion time).
  await call("POST", `/api/campaigns/${c.id}/sync`, { cursor: 0, contributions: [contribution("d1", 1, 100)] }, c.teamKey);
  const r = await (await call("POST", `/api/campaigns/${c.id}/sync`, { cursor: 0 }, c.teamKey)).json();
  assert.equal(r.contributions.length, 0);
  assert.deepEqual(r.deletions, [{ remoteId: "d1", kind: "c" }]);
});

test("rejects bad input", async () => {
  assert.equal((await call("POST", "/api/campaigns", { campaign: {} })).status, 400);
  const bad = await worker.fetch(new Request("https://x/api/campaigns", { method: "POST", body: "{not json" }), env);
  assert.equal(bad.status, 400);
});
