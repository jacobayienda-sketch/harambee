# Harambee Tracker — sharing server

Optional. Lets several treasurers share one Harambee live (each phone sends its M-Pesa payments and sees everyone else's) and gives the Harambee a **live public page** link that updates by itself.

It runs on **Cloudflare Workers + D1**. The free plan is plenty for Harambees: 100,000 requests a day, 5 GB of storage.

## What it stores
- Contributions and expenses of **shared** Harambees only, as the phones send them: names, phone numbers (often masked by M-Pesa), amounts, M-Pesa codes.
- The public page as rendered on the organiser's phone, with privacy settings already applied.
- Keys are stored **hashed**. Photos, voice notes and payments still waiting for review never leave the phone.

## Deploy (about 10 minutes, once)
1. Create a free Cloudflare account at https://dash.cloudflare.com/sign-up.
2. On a computer with Node.js 18+:
   ```
   cd server
   npx wrangler login
   npx wrangler d1 create harambee
   ```
   Copy the `database_id` it prints into `wrangler.toml`.
3. Create the tables, then deploy:
   ```
   npx wrangler d1 execute harambee --remote --file=schema.sql
   npx wrangler deploy
   ```
   Wrangler prints your server address, e.g. `https://harambee-sharing.<you>.workers.dev`.
4. In the app: **Settings → Live sharing → Server address**, then paste that address.

## Using it
- **Organiser:** open the Harambee → ⋮ → **Live sharing** → *Start sharing*. You get a **team code** to send to co-treasurers and a **public link** for the group.
- **Co-treasurer:** Home → ⋮ → **Join a shared Harambee** → paste the team code.
- Phones sync when the app opens, after changes, and every 15 minutes in the background.
- Only the organiser can change the Harambee's details and the public page. Everyone on the team can add, correct and remove records; the latest edit wins.

## API
| | |
|---|---|
| `POST /api/campaigns` | create → `{ id, adminKey, teamKey, publicId }` |
| `POST /api/join` | `{ id, key }` → `{ id, publicId, campaign }` |
| `POST /api/campaigns/:id/sync` | `Authorization: Bearer <key>`; send changes since `cursor`, receive the team's |
| `GET /c/:publicId` | live public page (scripts blocked by Content-Security-Policy) |

## Tests
`node --test test/*.test.mjs` runs the Worker against SQLite (Node 22+).
