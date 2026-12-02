// Tiny push relay: PocketBase -> FCM HTTP v1.
// Runs in DRY RUN mode (logs instead of sending) until a Firebase service-account key
// exists at GOOGLE_APPLICATION_CREDENTIALS.
const http = require("http");
const fs = require("fs");

const PORT = 8080;
const SECRET = process.env.PUSH_HELPER_SECRET || "";
const CRED = process.env.GOOGLE_APPLICATION_CREDENTIALS || "/secrets/firebase-service-account.json";

let messaging = null;
if (fs.existsSync(CRED)) {
  const admin = require("firebase-admin");
  admin.initializeApp({ credential: admin.credential.cert(JSON.parse(fs.readFileSync(CRED, "utf8"))) });
  messaging = admin.messaging();
  console.log("FCM enabled");
} else {
  console.log(`DRY RUN: no Firebase credentials at ${CRED}; pushes will only be logged`);
}

const DEAD_TOKEN_CODES = new Set([
  "messaging/registration-token-not-registered",
  "messaging/invalid-registration-token",
]);
// Note: "messaging/invalid-argument" is about the message, not the phone, so it must not delete tokens.

function reply(res, code, obj) {
  res.writeHead(code, { "content-type": "application/json" });
  res.end(JSON.stringify(obj));
}

http.createServer((req, res) => {
  if (req.method === "GET" && req.url === "/health") return reply(res, 200, { ok: true, dryRun: !messaging });
  if (req.method !== "POST" || req.url !== "/notify") return reply(res, 404, { error: "not found" });
  if (!SECRET || req.headers["x-push-secret"] !== SECRET) return reply(res, 401, { error: "bad secret" });

  let raw = "";
  req.on("data", (c) => {
    raw += c;
    if (raw.length > 64 * 1024) req.destroy();
  });
  req.on("end", async () => {
    let body;
    try { body = JSON.parse(raw); } catch { return reply(res, 400, { error: "bad json" }); }
    const tokens = Array.isArray(body.tokens) ? body.tokens.filter(Boolean).slice(0, 500) : [];
    const data = {};
    for (const [k, v] of Object.entries(body.data || {})) data[k] = String(v ?? "");
    if (tokens.length === 0) return reply(res, 200, { sent: 0, invalid: [] });

    if (!messaging) {
      console.log(`[dry-run] would push to ${tokens.length} device(s):`, data);
      return reply(res, 200, { sent: 0, dryRun: true, invalid: [] });
    }

    try {
      const out = await messaging.sendEachForMulticast({
        tokens,
        data,
        android: { priority: "high", ttl: 6 * 60 * 60 * 1000 },
      });
      const invalid = [];
      out.responses.forEach((r, i) => {
        if (!r.success && r.error && DEAD_TOKEN_CODES.has(r.error.code)) invalid.push(tokens[i]);
        if (!r.success) console.warn(`FCM rejected device ${i + 1}/${tokens.length}:`, r.error && r.error.code, "-", r.error && r.error.message);
      });
      console.log(`sent ${data.type || "push"} to ${out.successCount}/${tokens.length} device(s)`);
      reply(res, 200, { sent: out.successCount, invalid });
    } catch (err) {
      console.error("FCM error", err);
      reply(res, 502, { error: "fcm failed" });
    }
  });
}).listen(PORT, () => console.log(`push helper listening on :${PORT}`));
