/**
 * Poke server for Floating Dhikr Bubble (Cloudflare Worker + D1).
 *
 * Accounts are phone number + password. People add each other by phone number and can
 * "poke" each other with a dhikr. A poke is pushed to the other phone with Firebase Cloud
 * Messaging (FCM), which wakes the app even when it is closed, and is also kept in an inbox
 * the app reads when it opens, in case the push did not arrive.
 *
 * Secrets / settings (see server/README.md):
 *   FCM_SERVICE_ACCOUNT  secret: the Firebase service-account JSON (only the server has it)
 *   FIREBASE_API_KEY, FIREBASE_APP_ID, FIREBASE_SENDER_ID, FIREBASE_PROJECT_ID
 *                        public values the app needs to register for pushes
 */

const DAY = 86_400_000;
const HOUR = 3_600_000;
const PBKDF2_ITERATIONS = 100_000; // the most Workers allow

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

  if (p === "/" && m === "GET") return json({ ok: true, name: "dhikr-poke" });
  if (p === "/config" && m === "GET") return json(firebaseConfig(env));
  if (p === "/signup" && m === "POST") return signup(env, await body(req));
  if (p === "/login" && m === "POST") return login(env, await body(req));

  const me = await auth(req, env);
  if (p === "/logout" && m === "POST") return logout(req, env);
  if (p === "/me" && m === "GET") return json({ user: pub(me) });
  if (p === "/me" && m === "POST") return updateMe(env, me, await body(req));
  if (p === "/me" && m === "DELETE") return deleteMe(env, me);
  if (p === "/contacts" && m === "GET") return listContacts(env, me);
  if (p === "/contacts" && m === "POST") return addContact(env, me, await body(req));

  let r;
  if ((r = p.match(/^\/contacts\/(\d+)$/)) && m === "DELETE") return removeContact(env, me, +r[1]);
  if ((r = p.match(/^\/contacts\/(\d+)\/block$/)) && m === "POST") return setBlocked(env, me, +r[1], (await body(req)).blocked !== false);
  if (p === "/pokes" && m === "POST") return poke(env, me, await body(req));
  if (p === "/pokes/inbox" && m === "GET") return inbox(env, me);
  if ((r = p.match(/^\/pokes\/(\d+)\/ack$/)) && m === "POST") return ack(env, me, +r[1]);
  if ((r = p.match(/^\/pokes\/(\d+)\/done$/)) && m === "POST") return done(env, me, +r[1]);
  fail(404, "not_found");
}

// ---------------------------------------------------------------- helpers

/** "+964 770 123 4567", "00964770…" → "+964770…". Country code is required. */
function normPhone(s) {
  let t = String(s || "").replace(/[\s\-().]/g, "");
  if (t.startsWith("00")) t = "+" + t.slice(2);
  if (!/^\+[1-9]\d{6,14}$/.test(t)) fail(400, "bad_phone");
  return t;
}

const pub = (u) => ({ id: u.id, name: u.name, phone: u.phone });

function hex(buf) {
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
function unhex(s) {
  return new Uint8Array(s.match(/../g).map((h) => parseInt(h, 16)));
}
function b64url(bytes) {
  let s = "";
  for (const b of new Uint8Array(bytes)) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
async function sha256(s) {
  return hex(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s)));
}
async function hashPassword(pw, saltHex) {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(pw), "PBKDF2", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits(
    { name: "PBKDF2", salt: unhex(saltHex), iterations: PBKDF2_ITERATIONS, hash: "SHA-256" }, key, 256);
  return hex(bits);
}
function sameString(a, b) {
  if (a.length !== b.length) return false;
  let x = 0;
  for (let i = 0; i < a.length; i++) x |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return x === 0;
}

/** Throws 429 if [kind]/[key] happened [max] times in the last [windowMs]; otherwise records one. */
async function limit(env, kind, key, max, windowMs, record = true) {
  const since = Date.now() - windowMs;
  const row = await env.DB.prepare("SELECT COUNT(*) AS n FROM attempts WHERE kind = ? AND key = ? AND ts > ?")
    .bind(kind, key, since).first();
  if (row.n >= max) fail(429, "too_many");
  if (record) await env.DB.prepare("INSERT INTO attempts (kind, key, ts) VALUES (?, ?, ?)").bind(kind, key, Date.now()).run();
}

function cleanName(s) {
  const n = String(s || "").replace(/\s+/g, " ").trim().slice(0, 40);
  if (!n) fail(400, "bad_name");
  return n;
}

async function newSession(env, user) {
  const token = b64url(crypto.getRandomValues(new Uint8Array(32)));
  await env.DB.prepare("INSERT INTO sessions (token_hash, user_id, created_at) VALUES (?, ?, ?)")
    .bind(await sha256(token), user.id, Date.now()).run();
  return json({ token, user: pub(user) });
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

async function signup(env, b) {
  const phone = normPhone(b.phone);
  const name = cleanName(b.name);
  const pw = String(b.password || "");
  if (pw.length < 6 || pw.length > 128) fail(400, "bad_password");
  await limit(env, "signup", phone, 5, DAY);
  const exists = await env.DB.prepare("SELECT id FROM users WHERE phone = ?").bind(phone).first();
  if (exists) fail(409, "phone_taken");
  const salt = hex(crypto.getRandomValues(new Uint8Array(16)));
  const hash = await hashPassword(pw, salt);
  const res = await env.DB.prepare(
    "INSERT INTO users (phone, name, pw_hash, pw_salt, created_at) VALUES (?, ?, ?, ?, ?)"
  ).bind(phone, name, hash, salt, Date.now()).run();
  return newSession(env, { id: res.meta.last_row_id, phone, name });
}

async function login(env, b) {
  const phone = normPhone(b.phone);
  const pw = String(b.password || "");
  // At most 10 wrong passwords per number per hour.
  await limit(env, "login", phone, 10, HOUR, false);
  const u = await env.DB.prepare("SELECT * FROM users WHERE phone = ?").bind(phone).first();
  const ok = u && sameString(await hashPassword(pw, u.pw_salt), u.pw_hash);
  if (!ok) {
    await env.DB.prepare("INSERT INTO attempts (kind, key, ts) VALUES ('login', ?, ?)").bind(phone, Date.now()).run();
    fail(401, "wrong_login");
  }
  return newSession(env, u);
}

async function logout(req, env) {
  const token = (req.headers.get("authorization") || "").slice(7);
  await env.DB.prepare("DELETE FROM sessions WHERE token_hash = ?").bind(await sha256(token)).run();
  return json({ ok: true });
}

async function updateMe(env, me, b) {
  if (b.name !== undefined) {
    me.name = cleanName(b.name);
    await env.DB.prepare("UPDATE users SET name = ? WHERE id = ?").bind(me.name, me.id).run();
  }
  if (b.fcm !== undefined) {
    const t = b.fcm ? String(b.fcm).slice(0, 4096) : null;
    // A phone's token belongs to whoever signed in on it last.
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

// ---------------------------------------------------------------- people

async function listContacts(env, me) {
  const { results } = await env.DB.prepare(
    "SELECT u.id, u.name, u.phone, c.blocked FROM contacts c JOIN users u ON u.id = c.contact_id " +
    "WHERE c.owner_id = ? ORDER BY c.blocked, u.name COLLATE NOCASE"
  ).bind(me.id).all();
  return json({ contacts: results.map((r) => ({ ...pub(r), blocked: !!r.blocked })) });
}

async function addContact(env, me, b) {
  const phone = normPhone(b.phone);
  // Looking people up by number is limited so the list of users can't be scraped.
  await limit(env, "lookup", String(me.id), 60, DAY);
  const u = await env.DB.prepare("SELECT * FROM users WHERE phone = ?").bind(phone).first();
  if (!u) fail(404, "not_on_app");
  if (u.id === me.id) fail(400, "is_you");
  await env.DB.prepare(
    "INSERT INTO contacts (owner_id, contact_id, blocked, created_at) VALUES (?, ?, 0, ?) " +
    "ON CONFLICT (owner_id, contact_id) DO UPDATE SET blocked = 0"
  ).bind(me.id, u.id, Date.now()).run();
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
    from_id: String(me.id), from_name: me.name, from_phone: me.phone, at: String(now),
  });
  return json({ ok: true, id, pushed });
}

/** Pokes the phone has not shown yet (the push may not have arrived). */
async function inbox(env, me) {
  const { results } = await env.DB.prepare(
    "SELECT p.id, p.text, p.count, p.created_at, u.id AS from_id, u.name AS from_name, u.phone AS from_phone " +
    "FROM pokes p JOIN users u ON u.id = p.from_id " +
    "WHERE p.to_id = ? AND p.acked_at IS NULL AND p.created_at > ? ORDER BY p.id LIMIT 20"
  ).bind(me.id, Date.now() - 2 * DAY).all();
  return json({
    pokes: results.map((r) => ({
      id: r.id, text: r.text, count: r.count, at: r.created_at,
      from: { id: r.from_id, name: r.from_name, phone: r.from_phone },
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
      from_id: String(me.id), from_name: me.name, from_phone: me.phone,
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
