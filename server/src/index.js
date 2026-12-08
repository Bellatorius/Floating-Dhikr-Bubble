/**
 * Poke server for Floating Dhikr Bubble (Cloudflare Worker + D1).
 *
 * No sign-in: the first time someone opens the Poke screen they type their name and get a
 * short friend code (e.g. K7P2QX) and a token the phone keeps. Friends add each other by
 * typing or scanning that code, then "poke" each other with a dhikr. A poke is pushed to the
 * other phone with Firebase Cloud Messaging (FCM), which wakes the app even when it is closed,
 * and is also kept in an inbox the app reads when it opens, in case the push did not arrive.
 *
 * Secrets / settings (see server/README.md):
 *   FCM_SERVICE_ACCOUNT  secret: the Firebase service-account JSON (only the server has it)
 *   FIREBASE_API_KEY     secret: public app key, kept out of the repo
 *   FIREBASE_APP_ID, FIREBASE_SENDER_ID, FIREBASE_PROJECT_ID   public values for the app
 */

const DAY = 86_400_000;
const CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"; // no 0/O, 1/I/L
const CODE_LENGTH = 6;
const APP_URL = "https://github.com/Bellatorius/Floating-Dhikr-Bubble/releases/latest";
const APP_PACKAGE = "com.dhikr.bubble";
// SHA-256 of the app's public signing certificate (app/signing.p12, not a secret). Lets Android
// open /f/CODE links (a phone camera scanning a friend QR) straight in the app.
const APP_CERT = "13:0B:1C:B8:E5:51:64:38:B7:2D:CE:BB:3C:E8:B3:E7:51:92:2C:D9:37:4D:5F:33:27:D2:D2:16:19:ED:86:81";

export default {
  async fetch(req, env) {
    try {
      return await route(req, env);
    } catch (e) {
      if (e instanceof HttpError) return json({ error: e.code }, e.status);
      console.error(e && e.stack || e);
      return json({ error: "server_error" }, 500);
    }
  },
};

class HttpError extends Error {
  constructor(status, code) { super(code); this.status = status; this.code = code; }
}
const fail = (status, code) => { throw new HttpError(status, code); };

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

async function body(req) {
  try { return await req.json(); } catch { fail(400, "bad_json"); }
}

async function route(req, env) {
  const url = new URL(req.url);
  const p = url.pathname.replace(/\/+$/, "") || "/";
  const m = req.method;
  let r;

  if (p === "/" && m === "GET") return json({ ok: true, name: "dhikr-poke" });
  if (p === "/config" && m === "GET") return json(firebaseConfig(env));
  if (p === "/.well-known/assetlinks.json" && m === "GET") return json([{
    relation: ["delegate_permission/common.handle_all_urls"],
    target: { namespace: "android_app", package_name: APP_PACKAGE, sha256_cert_fingerprints: [APP_CERT] },
  }]);
  if (p === "/register" && m === "POST") return register(req, env, await body(req));
  // What a phone camera opens when it scans a friend code that isn't scanned in the app.
  if ((r = p.match(/^\/f\/([A-Za-z0-9-]+)$/)) && m === "GET") return friendPage(env, r[1], url);

  const me = await auth(req, env);
  if (p === "/me" && m === "GET") return json({ user: pub(me) });
  if (p === "/me" && m === "POST") return updateMe(env, me, await body(req));
  if (p === "/me" && m === "DELETE") return deleteMe(env, me);
  if (p === "/contacts" && m === "GET") return listContacts(env, me);
  if (p === "/contacts" && m === "POST") return addContact(env, me, await body(req));
  if ((r = p.match(/^\/contacts\/(\d+)$/)) && m === "DELETE") return removeContact(env, me, +r[1]);
  if ((r = p.match(/^\/contacts\/(\d+)\/block$/)) && m === "POST") return setBlocked(env, me, +r[1], (await body(req)).blocked !== false);
  if (p === "/pokes" && m === "POST") return poke(env, me, await body(req));
  if (p === "/pokes/inbox" && m === "GET") return inbox(env, me);
  if ((r = p.match(/^\/pokes\/(\d+)\/ack$/)) && m === "POST") return ack(env, me, +r[1]);
  if ((r = p.match(/^\/pokes\/(\d+)\/done$/)) && m === "POST") return done(env, me, +r[1]);
  fail(404, "not_found");
}

// ---------------------------------------------------------------- helpers

/** "k7p-2qx", "K7P 2QX", or a scanned link ending in the code → "K7P2QX". */
function normCode(s) {
  let t = String(s || "").trim().toUpperCase();
  const m = t.match(/\/F\/([A-Z0-9-]+)\/?$/);
  if (m) t = m[1];
  t = t.replace(/[^A-Z0-9]/g, "").replace(/O/g, "0").replace(/[IL]/g, "1");
  if (t.length !== CODE_LENGTH) fail(400, "bad_code");
  return t;
}

function newCode() {
  const bytes = crypto.getRandomValues(new Uint8Array(CODE_LENGTH));
  return [...bytes].map((b) => CODE_ALPHABET[b % CODE_ALPHABET.length]).join("");
}

const pub = (u) => ({ id: u.id, name: u.name, code: u.code });

function hex(buf) {
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function b64url(bytes) {
  let s = "";
  for (const b of new Uint8Array(bytes)) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
async function sha256(s) {
  return hex(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s)));
}
function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

/** Throws 429 if [kind]/[key] happened [max] times in the last [windowMs]; otherwise records one. */
async function limit(env, kind, key, max, windowMs) {
  const since = Date.now() - windowMs;
  const row = await env.DB.prepare("SELECT COUNT(*) AS n FROM attempts WHERE kind = ? AND key = ? AND ts > ?")
    .bind(kind, key, since).first();
  if (row.n >= max) fail(429, "too_many");
  await env.DB.prepare("INSERT INTO attempts (kind, key, ts) VALUES (?, ?, ?)").bind(kind, key, Date.now()).run();
}

function cleanName(s) {
  const n = String(s || "").replace(/\s+/g, " ").trim().slice(0, 40);
  if (!n) fail(400, "bad_name");
  return n;
}

async function auth(req, env) {
  const h = req.headers.get("authorization") || "";
  const token = h.startsWith("Bearer ") ? h.slice(7) : "";
  if (!token) fail(401, "signed_out");
  const u = await env.DB.prepare(
    "SELECT u.* FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.token_hash = ?"
  ).bind(await sha256(token)).first();
  if (!u) fail(401, "signed_out");
  return u;
}

// ---------------------------------------------------------------- accounts

/** First use: a name in, a friend code and a token out. */
async function register(req, env, b) {
  const name = cleanName(b.name);
  const ip = req.headers.get("cf-connecting-ip") || "?";
  await limit(env, "register", ip, 20, DAY);
  let id = null, code = null;
  for (let i = 0; i < 8 && id === null; i++) {
    code = newCode();
    try {
      const res = await env.DB.prepare("INSERT INTO users (code, name, created_at) VALUES (?, ?, ?)")
        .bind(code, name, Date.now()).run();
      id = res.meta.last_row_id;
    } catch (e) {
      if (!String(e).includes("UNIQUE")) throw e; // code taken: try another
    }
  }
  if (id === null) fail(500, "server_error");
  const token = b64url(crypto.getRandomValues(new Uint8Array(32)));
  await env.DB.prepare("INSERT INTO sessions (token_hash, user_id, created_at) VALUES (?, ?, ?)")
    .bind(await sha256(token), id, Date.now()).run();
  return json({ token, user: { id, name, code } });
}

async function updateMe(env, me, b) {
  if (b.name !== undefined) {
    me.name = cleanName(b.name);
    await env.DB.prepare("UPDATE users SET name = ? WHERE id = ?").bind(me.name, me.id).run();
  }
  if (b.fcm !== undefined) {
    const t = b.fcm ? String(b.fcm).slice(0, 4096) : null;
    // A phone's token belongs to whoever registered on it last.
    if (t) await env.DB.prepare("UPDATE users SET fcm = NULL WHERE fcm = ? AND id != ?").bind(t, me.id).run();
    await env.DB.prepare("UPDATE users SET fcm = ? WHERE id = ?").bind(t, me.id).run();
  }
  return json({ user: pub(me) });
}

async function deleteMe(env, me) {
  await env.DB.batch([
    env.DB.prepare("DELETE FROM sessions WHERE user_id = ?").bind(me.id),
    env.DB.prepare("DELETE FROM contacts WHERE owner_id = ? OR contact_id = ?").bind(me.id, me.id),
    env.DB.prepare("DELETE FROM pokes WHERE from_id = ? OR to_id = ?").bind(me.id, me.id),
    env.DB.prepare("DELETE FROM users WHERE id = ?").bind(me.id),
  ]);
  return json({ ok: true });
}

// ---------------------------------------------------------------- friends

async function listContacts(env, me) {
  const { results } = await env.DB.prepare(
    "SELECT u.id, u.name, u.code, c.blocked FROM contacts c JOIN users u ON u.id = c.contact_id " +
    "WHERE c.owner_id = ? ORDER BY c.blocked, u.name COLLATE NOCASE"
  ).bind(me.id).all();
  return json({ contacts: results.map((r) => ({ ...pub(r), blocked: !!r.blocked })) });
}

/**
 * Adds a friend by code. Adding works both ways, so the friend can poke back
 * without typing your code.
 */
async function addContact(env, me, b) {
  const code = normCode(b.code);
  // Look-ups are limited so codes can't be guessed in bulk.
  await limit(env, "lookup", String(me.id), 60, DAY);
  const u = await env.DB.prepare("SELECT * FROM users WHERE code = ?").bind(code).first();
  if (!u) fail(404, "no_such_code");
  if (u.id === me.id) fail(400, "is_you");
  const now = Date.now();
  await env.DB.batch([
    env.DB.prepare(
      "INSERT INTO contacts (owner_id, contact_id, blocked, created_at) VALUES (?, ?, 0, ?) " +
      "ON CONFLICT (owner_id, contact_id) DO UPDATE SET blocked = 0"
    ).bind(me.id, u.id, now),
    // The other side gets you too, unless they blocked you.
    env.DB.prepare(
      "INSERT INTO contacts (owner_id, contact_id, blocked, created_at) VALUES (?, ?, 0, ?) " +
      "ON CONFLICT (owner_id, contact_id) DO NOTHING"
    ).bind(u.id, me.id, now),
  ]);
  return json({ contact: { ...pub(u), blocked: false } });
}

async function removeContact(env, me, id) {
  await env.DB.prepare("DELETE FROM contacts WHERE owner_id = ? AND contact_id = ? AND blocked = 0").bind(me.id, id).run();
  return json({ ok: true });
}

async function setBlocked(env, me, id, blocked) {
  const u = await env.DB.prepare("SELECT id FROM users WHERE id = ?").bind(id).first();
  if (!u) fail(404, "not_found");
  await env.DB.prepare(
    "INSERT INTO contacts (owner_id, contact_id, blocked, created_at) VALUES (?, ?, ?, ?) " +
    "ON CONFLICT (owner_id, contact_id) DO UPDATE SET blocked = excluded.blocked"
  ).bind(me.id, id, blocked ? 1 : 0, Date.now()).run();
  return json({ ok: true, blocked });
}

async function friendPage(env, raw, url) {
  let code = "";
  try { code = normCode(raw); } catch { /* shown as unknown */ }
  const u = code ? await env.DB.prepare("SELECT name, code FROM users WHERE code = ?").bind(code).first() : null;
  const title = u ? `${escapeHtml(u.name)} · Dhikr Bubble` : "Dhikr Bubble";
  const pretty = u ? `${u.code.slice(0, 3)}-${u.code.slice(3)}` : "";
  const html = `<!DOCTYPE html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>${title}</title>
<style>body{font-family:system-ui,sans-serif;max-width:28rem;margin:3rem auto;padding:0 1.25rem;line-height:1.5;color:#1c2b27}
.code{font-size:2.2rem;font-weight:700;letter-spacing:.12em;margin:.5rem 0 1rem}a{color:#2E7D6B}
.btn{display:inline-block;background:#2E7D6B;color:#fff;text-decoration:none;padding:.7rem 1.3rem;border-radius:2rem;font-weight:600;margin:.25rem 0 1rem}</style></head><body>
${u ? `<p>Add <b>${escapeHtml(u.name)}</b> in Dhikr Bubble with this code:</p><div class="code">${pretty}</div>
<a class="btn" href="intent://${url.host}/f/${u.code}#Intent;scheme=https;package=${APP_PACKAGE};S.browser_fallback_url=${encodeURIComponent(APP_URL)};end">Open in the app</a>
<p>Or open the app → <b>Poke friends</b> → <b>Scan QR</b> / <b>Add friend</b>.</p>` : `<p>This friend code isn't known.</p>`}
<p>Don't have the app yet? <a href="${APP_URL}">Download Dhikr Bubble</a>.</p></body></html>`;
  return new Response(html, { headers: { "content-type": "text/html; charset=utf-8" } });
}

// ---------------------------------------------------------------- pokes

async function poke(env, me, b) {
  const to = Number(b.to);
  const text = String(b.text || "").replace(/\s+/g, " ").trim().slice(0, 300);
  const count = Math.max(1, Math.min(1000, Math.floor(Number(b.count) || 1)));
  if (!text) fail(400, "bad_text");
  const target = await env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(to).first();
  if (!target || target.id === me.id) fail(404, "not_found");

  await limit(env, "poke", String(me.id), 100, DAY);
  const recent = await env.DB.prepare(
    "SELECT COUNT(*) AS n FROM pokes WHERE from_id = ? AND to_id = ? AND created_at > ?"
  ).bind(me.id, to, Date.now() - 10_000).first();
  if (recent.n > 0) fail(429, "too_fast");

  // Pokes from someone the receiver blocked are dropped without telling the sender.
  const blocked = await env.DB.prepare(
    "SELECT 1 FROM contacts WHERE owner_id = ? AND contact_id = ? AND blocked = 1"
  ).bind(to, me.id).first();
  if (blocked) return json({ ok: true, pushed: false });

  const now = Date.now();
  const res = await env.DB.prepare(
    "INSERT INTO pokes (from_id, to_id, text, count, created_at) VALUES (?, ?, ?, ?, ?)"
  ).bind(me.id, to, text, count, now).run();
  const id = res.meta.last_row_id;
  const pushed = await push(env, target, {
    type: "poke", id: String(id), text, count: String(count),
    from_id: String(me.id), from_name: me.name, from_code: me.code || "", at: String(now),
  });
  return json({ ok: true, id, pushed });
}

/** Pokes the phone has not shown yet (the push may not have arrived). */
async function inbox(env, me) {
  const { results } = await env.DB.prepare(
    "SELECT p.id, p.text, p.count, p.created_at, u.id AS from_id, u.name AS from_name, u.code AS from_code " +
    "FROM pokes p JOIN users u ON u.id = p.from_id " +
    "WHERE p.to_id = ? AND p.acked_at IS NULL AND p.created_at > ? ORDER BY p.id LIMIT 20"
  ).bind(me.id, Date.now() - 2 * DAY).all();
  return json({
    pokes: results.map((r) => ({
      id: r.id, text: r.text, count: r.count, at: r.created_at,
      from: { id: r.from_id, name: r.from_name, code: r.from_code },
    })),
  });
}

async function ack(env, me, id) {
  await env.DB.prepare("UPDATE pokes SET acked_at = ? WHERE id = ? AND to_id = ? AND acked_at IS NULL")
    .bind(Date.now(), id, me.id).run();
  return json({ ok: true });
}

/** The receiver finished the dhikr: let the sender know. */
async function done(env, me, id) {
  const p = await env.DB.prepare("SELECT * FROM pokes WHERE id = ? AND to_id = ?").bind(id, me.id).first();
  if (!p) fail(404, "not_found");
  if (p.done_at) return json({ ok: true });
  await env.DB.prepare("UPDATE pokes SET done_at = ?, acked_at = COALESCE(acked_at, ?) WHERE id = ?")
    .bind(Date.now(), Date.now(), id).run();
  const sender = await env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(p.from_id).first();
  if (sender) {
    await push(env, sender, {
      type: "done", id: String(id), text: p.text, count: String(p.count),
      from_id: String(me.id), from_name: me.name, from_code: me.code || "",
    });
  }
  return json({ ok: true });
}

// ---------------------------------------------------------------- Firebase Cloud Messaging

function firebaseConfig(env) {
  if (!env.FIREBASE_PROJECT_ID || !env.FIREBASE_APP_ID) return { push: false };
  return {
    push: true,
    apiKey: env.FIREBASE_API_KEY,
    appId: env.FIREBASE_APP_ID,
    senderId: env.FIREBASE_SENDER_ID,
    projectId: env.FIREBASE_PROJECT_ID,
  };
}

let cachedToken = null; // { token, exp }

/** OAuth access token for FCM, made from the service account (a signed JWT). */
async function fcmAccessToken(sa) {
  if (cachedToken && cachedToken.exp > Date.now() + 60_000) return cachedToken.token;
  const now = Math.floor(Date.now() / 1000);
  const enc = (o) => b64url(new TextEncoder().encode(JSON.stringify(o)));
  const unsigned = enc({ alg: "RS256", typ: "JWT" }) + "." + enc({
    iss: sa.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now, exp: now + 3600,
  });
  const pem = sa.private_key.replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey("pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned));
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=" + unsigned + "." + b64url(sig),
  });
  const j = await res.json();
  if (!j.access_token) throw new Error("FCM auth failed: " + JSON.stringify(j));
  cachedToken = { token: j.access_token, exp: Date.now() + (j.expires_in || 3600) * 1000 };
  return cachedToken.token;
}

/** Sends a data-only, high-priority push. Returns true if FCM accepted it. */
async function push(env, user, data) {
  if (!user.fcm || !env.FCM_SERVICE_ACCOUNT) return false;
  try {
    const sa = JSON.parse(env.FCM_SERVICE_ACCOUNT);
    const token = await fcmAccessToken(sa);
    const res = await fetch(`https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`, {
      method: "POST",
      headers: { authorization: "Bearer " + token, "content-type": "application/json" },
      body: JSON.stringify({ message: { token: user.fcm, data, android: { priority: "HIGH", ttl: "86400s" } } }),
    });
    if (res.ok) return true;
    const err = await res.text();
    // The app was uninstalled or the token changed: forget it.
    if (res.status === 404 || err.includes("UNREGISTERED")) {
      await env.DB.prepare("UPDATE users SET fcm = NULL WHERE id = ?").bind(user.id).run();
    }
    console.error("FCM", res.status, err);
    return false;
  } catch (e) {
    console.error("FCM", e && e.stack || e);
    return false;
  }
}
