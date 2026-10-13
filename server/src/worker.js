// Harambee Tracker sharing server — Cloudflare Worker + D1.
// Lets several treasurers' phones share one Harambee, and serves a live public page.
//
//   POST /api/campaigns              create a shared Harambee  -> { id, adminKey, teamKey, publicId }
//   POST /api/join                   { id, key }              -> { id, publicId, campaign }
//   POST /api/campaigns/:id/sync     (Authorization: Bearer <key>) send changes, receive the team's
//   GET  /c/:publicId                live public page (HTML rendered on the organiser's phone, privacy applied)
//
// Phones keep the full records; the server only relays changes. Keys are stored hashed.

const MAX_BODY = 2 * 1024 * 1024;
const PAGE_LIMIT = 2000;

const json = (body, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" } });

const error = (status, message) => json({ error: message }, status);

function randomId(bytes) {
  const a = new Uint8Array(bytes);
  crypto.getRandomValues(a);
  return Array.from(a, (b) => b.toString(16).padStart(2, "0")).join("");
}

async function sha256(text) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return Array.from(new Uint8Array(digest), (b) => b.toString(16).padStart(2, "0")).join("");
}

async function readJson(request) {
  const length = Number(request.headers.get("content-length") || 0);
  if (length > MAX_BODY) throw Object.assign(new Error("Too large"), { status: 413 });
  const text = await request.text();
  if (text.length > MAX_BODY) throw Object.assign(new Error("Too large"), { status: 413 });
  try {
    return JSON.parse(text || "{}");
  } catch {
    throw Object.assign(new Error("Invalid JSON"), { status: 400 });
  }
}

/** Returns "admin" | "team" | null for the key presented for campaign [row]. */
async function role(row, key) {
  if (!row || !key) return null;
  const h = await sha256(key);
  if (h === row.admin_hash) return "admin";
  if (h === row.team_hash) return "team";
  return null;
}

function validInfo(info) {
  return info && typeof info === "object" && typeof info.name === "string" && info.name.length > 0 && info.name.length <= 200;
}

async function create(env, request) {
  const body = await readJson(request);
  if (!validInfo(body.campaign)) return error(400, "campaign.name is required");
  const id = randomId(8);
  const adminKey = "a_" + randomId(16);
  const teamKey = "t_" + randomId(16);
  const publicId = randomId(8);
  const now = Date.now();
  await env.DB.prepare(
    "INSERT INTO campaigns (id, admin_hash, team_hash, public_id, info, created_at, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?6)",
  ).bind(id, await sha256(adminKey), await sha256(teamKey), publicId, JSON.stringify(body.campaign), now).run();
  return json({ id, adminKey, teamKey, publicId }, 201);
}

async function join(env, request) {
  const body = await readJson(request);
  const row = await env.DB.prepare("SELECT * FROM campaigns WHERE id = ?1").bind(String(body.id || "")).first();
  if (!(await role(row, String(body.key || "")))) return error(403, "Wrong Harambee code or key");
  return json({ id: row.id, publicId: row.public_id, campaign: JSON.parse(row.info) });
}

function cleanItem(kind, item) {
  if (!item || typeof item.remoteId !== "string" || item.remoteId.length === 0 || item.remoteId.length > 100) return null;
  if (typeof item.updatedAt !== "number" || typeof item.amountCents !== "number") return null;
  return { kind, remoteId: item.remoteId, updatedAt: Math.floor(item.updatedAt), data: JSON.stringify(item) };
}

async function sync(env, request, id) {
  const row = await env.DB.prepare("SELECT * FROM campaigns WHERE id = ?1").bind(id).first();
  const key = (request.headers.get("authorization") || "").replace(/^Bearer\s+/i, "");
  const who = await role(row, key);
  if (!who) return error(403, "Not allowed");
  const body = await readJson(request);
  const cursor = Math.max(0, Number(body.cursor) || 0);
  const now = Date.now();
  const statements = [];

  // Only the organiser can change the Harambee's details or the public page.
  if (who === "admin") {
    if (validInfo(body.campaign)) {
      statements.push(env.DB.prepare("UPDATE campaigns SET info = ?2, updated_at = ?3 WHERE id = ?1").bind(id, JSON.stringify(body.campaign), now));
    }
    if (typeof body.publicHtml === "string" && body.publicHtml.length < MAX_BODY) {
      statements.push(env.DB.prepare("UPDATE campaigns SET public_html = ?2 WHERE id = ?1").bind(id, body.publicHtml));
    }
  }

  const upsert = (kind, remoteId, data, updatedAt, deleted) =>
    env.DB.prepare(
      `INSERT INTO items (campaign_id, remote_id, kind, data, updated_at, deleted, seq)
       VALUES (?1, ?2, ?3, ?4, ?5, ?6, (SELECT COALESCE(MAX(seq), 0) + 1 FROM items WHERE campaign_id = ?1))
       ON CONFLICT (campaign_id, remote_id) DO UPDATE SET
         data = excluded.data, kind = excluded.kind, updated_at = excluded.updated_at, deleted = excluded.deleted, seq = excluded.seq
       WHERE excluded.updated_at > items.updated_at OR (excluded.deleted = 1 AND items.deleted = 0)`,
    ).bind(id, remoteId, kind, data, updatedAt, deleted);

  for (const [kind, list] of [["c", body.contributions], ["e", body.expenses]]) {
    for (const raw of Array.isArray(list) ? list.slice(0, 5000) : []) {
      const item = cleanItem(kind, raw);
      if (item) statements.push(upsert(kind, item.remoteId, item.data, item.updatedAt, 0));
    }
  }
  for (const d of Array.isArray(body.deletions) ? body.deletions.slice(0, 5000) : []) {
    if (d && typeof d.remoteId === "string" && (d.kind === "c" || d.kind === "e")) statements.push(upsert(d.kind, d.remoteId, null, now, 1));
  }
  // D1 runs a batch as one transaction, so a failed sync changes nothing.
  for (let i = 0; i < statements.length; i += 100) await env.DB.batch(statements.slice(i, i + 100));

  const { results } = await env.DB.prepare(
    "SELECT remote_id, kind, data, deleted, seq FROM items WHERE campaign_id = ?1 AND seq > ?2 ORDER BY seq LIMIT ?3",
  ).bind(id, cursor, PAGE_LIMIT).all();
  const response = { cursor, contributions: [], expenses: [], deletions: [] };
  for (const r of results) {
    response.cursor = Math.max(response.cursor, r.seq);
    if (r.deleted) response.deletions.push({ remoteId: r.remote_id, kind: r.kind });
    else (r.kind === "c" ? response.contributions : response.expenses).push(JSON.parse(r.data));
  }
  const info = await env.DB.prepare("SELECT info FROM campaigns WHERE id = ?1").bind(id).first();
  response.campaign = JSON.parse(info.info);
  return json(response);
}

async function publicPage(env, publicId) {
  const row = await env.DB.prepare("SELECT public_html, info FROM campaigns WHERE public_id = ?1").bind(publicId).first();
  if (!row) return new Response("Not found", { status: 404 });
  const name = JSON.parse(row.info).name.replace(/[<>&"]/g, "");
  const html = row.public_html || `<!doctype html><meta charset="utf-8"><title>${name}</title><p style="font-family:sans-serif">${name}: the first update hasn't been shared yet.</p>`;
  return new Response(html, {
    headers: {
      "content-type": "text/html; charset=utf-8",
      "cache-control": "public, max-age=60",
      // The page is plain HTML + CSS; block scripts and outside requests.
      "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'",
      "x-content-type-options": "nosniff",
    },
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "");
    try {
      if (request.method === "POST" && path === "/api/campaigns") return await create(env, request);
      if (request.method === "POST" && path === "/api/join") return await join(env, request);
      const s = path.match(/^\/api\/campaigns\/([0-9a-f]{16})\/sync$/);
      if (request.method === "POST" && s) return await sync(env, request, s[1]);
      const p = path.match(/^\/c\/([0-9a-f]{16})$/);
      if (request.method === "GET" && p) return await publicPage(env, p[1]);
      if (request.method === "GET" && path === "") return new Response("Harambee Tracker sharing server is running.", { headers: { "content-type": "text/plain" } });
      return error(404, "Not found");
    } catch (e) {
      return error(e.status || 500, e.status ? e.message : "Server error");
    }
  },
};
