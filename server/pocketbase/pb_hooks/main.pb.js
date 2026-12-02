/// <reference path="../pb_data/types.d.ts" />

// ---------------------------------------------------------------------------
// Push to observers whenever the tracker logs a mood.
// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------
// Login code email: greet by role instead of the default "Hello,".
// ---------------------------------------------------------------------------
onMailerRecordOTPSend((e) => {
  const who = e.record.getString("role") === "observer" ? "daddy" : "kitten";
  const hello = "<p>Hello " + who + ",</p>";
  const html = e.message.html || "";
  e.message.html = /<p>\s*Hello,?\s*<\/p>/i.test(html) ? html.replace(/<p>\s*Hello,?\s*<\/p>/i, hello) : hello + html;
  e.next();
}, "users");

onRecordAfterCreateSuccess((e) => {
  e.next();
  try {
    require(`${__hooks}/utils.js`).notifyObservers(e.app, e.record);
  } catch (err) {
    e.app.logger().warn("notifyObservers error", "error", String(err));
  }
}, "mood_entries");

// Tags/note added after the mood tap -> observers get the update too.
onRecordAfterUpdateSuccess((e) => {
  e.next();
  try {
    require(`${__hooks}/utils.js`).notifyObservers(e.app, e.record);
  } catch (err) {
    e.app.logger().warn("notifyObservers (update) error", "error", String(err));
  }
}, "mood_entries");

// ---------------------------------------------------------------------------
// GET /api/mood/stats/{tracker}?month=YYYY-MM
// Monthly time-in-mood totals + per-day heatmap data. Tracker or their observers only.
// ---------------------------------------------------------------------------
routerAdd("GET", "/api/mood/stats/{tracker}", (e) => {
  const u = require(`${__hooks}/utils.js`);
  let tracker;
  try {
    tracker = $app.findRecordById("users", e.request.pathValue("tracker"));
  } catch (_) {
    throw new NotFoundError("tracker not found");
  }
  if (!u.canView(e.auth, tracker)) throw new ForbiddenError("not one of your trackers");

  const now = Date.now();
  const month = e.request.url.query().get("month") || u.currentMonth(tracker.getInt("tz_offset"), now);
  return e.json(200, u.computeStats($app, tracker, month, now));
}, $apis.requireAuth("users"));

// ---------------------------------------------------------------------------
// GET /api/mood/watching -> trackers I observe, with their latest mood (observer app + widget)
// ---------------------------------------------------------------------------
routerAdd("GET", "/api/mood/watching", (e) => {
  const u = require(`${__hooks}/utils.js`);
  const trackers = $app.findRecordsByFilter("users", "observers.id ?= {:me}", "name", 50, 0, { me: e.auth.id });
  return e.json(200, trackers.map((t) => ({
    id: t.id,
    name: u.displayName(t),
    latest: u.latestEntry($app, t.id),
  })));
}, $apis.requireAuth("users"));

// ---------------------------------------------------------------------------
// POST /api/mood/invite -> { code, expires }   (tracker only, valid 24h, one new code per 2 minutes)
// ---------------------------------------------------------------------------
routerAdd("POST", "/api/mood/invite", (e) => {
  if (e.auth.getString("role") !== "tracker") throw new ForbiddenError("only trackers can invite observers");
  const u = require(`${__hooks}/utils.js`);

  // Cooldown: one new code every 2 minutes per tracker.
  const COOLDOWN_MS = 2 * 60 * 1000;
  const recent = $app.findRecordsByFilter("invites", "tracker = {:t}", "-created", 1, 0, { t: e.auth.id });
  if (recent.length > 0) {
    const age = Date.now() - new Date(recent[0].getString("created").replace(" ", "T")).getTime();
    if (age < COOLDOWN_MS) {
      const wait = Math.ceil((COOLDOWN_MS - age) / 1000);
      throw new ApiError(429, "You can make a new code in " + wait + "s.", { retryAfter: wait });
    }
  }

  const rec = new Record($app.findCollectionByNameOrId("invites"));
  const code = $security.randomStringWithAlphabet(6, "ABCDEFGHJKLMNPQRSTUVWXYZ23456789");
  const expires = u.pbDate(Date.now() + 24 * 60 * 60 * 1000);
  rec.set("code", code);
  rec.set("tracker", e.auth.id);
  rec.set("expires", expires);
  $app.save(rec);
  return e.json(200, { code: code, expires: expires });
}, $apis.requireAuth("users"));

// ---------------------------------------------------------------------------
// POST /api/mood/redeem { code } -> adds caller as an observer of the inviting tracker
// ---------------------------------------------------------------------------
routerAdd("POST", "/api/mood/redeem", (e) => {
  const u = require(`${__hooks}/utils.js`);
  const code = String(e.requestInfo().body.code || "").toUpperCase().trim();

  let invite;
  try {
    invite = $app.findFirstRecordByFilter("invites", "code = {:c} && expires > @now", { c: code });
  } catch (_) {
    throw new NotFoundError("invalid or expired code");
  }

  const tracker = $app.findRecordById("users", invite.getString("tracker"));
  if (tracker.id === e.auth.id) throw new BadRequestError("you can't observe yourself");

  const observers = u.toArr(tracker.getStringSlice("observers"));
  if (observers.indexOf(e.auth.id) < 0) observers.push(e.auth.id);
  tracker.set("observers", observers);
  $app.save(tracker);
  $app.delete(invite);

  return e.json(200, { id: tracker.id, name: u.displayName(tracker) });
}, $apis.requireAuth("users"));

// ---------------------------------------------------------------------------
// POST /api/mood/device { token } -> register/refresh this phone's FCM token
// ---------------------------------------------------------------------------
routerAdd("POST", "/api/mood/device", (e) => {
  const token = String(e.requestInfo().body.token || "");
  if (!token) throw new BadRequestError("token required");

  let rec;
  try {
    rec = $app.findFirstRecordByFilter("devices", "token = {:t}", { t: token });
  } catch (_) {
    rec = new Record($app.findCollectionByNameOrId("devices"));
    rec.set("token", token);
  }
  rec.set("user", e.auth.id);
  $app.save(rec);
  return e.json(200, { ok: true });
}, $apis.requireAuth("users"));

// ---------------------------------------------------------------------------
// POST /api/mood/nudge { tracker, kind } -> observer asks the tracker for a mood update (push)
//   kind: "update" (the only one; optional)
//   Max one nudge per observer->tracker per minute.
// ---------------------------------------------------------------------------
routerAdd("POST", "/api/mood/nudge", (e) => {
  const u = require(`${__hooks}/utils.js`);
  const body = e.requestInfo().body;
  const kind = String(body.kind || "update");
  if (u.NUDGE_KINDS.indexOf(kind) < 0) throw new BadRequestError("unknown nudge kind");

  let tracker;
  try {
    tracker = $app.findRecordById("users", String(body.tracker || ""));
  } catch (_) {
    throw new NotFoundError("tracker not found");
  }
  if (tracker.id === e.auth.id || !u.canView(e.auth, tracker)) throw new ForbiddenError("not one of your trackers");

  const key = "nudge:" + e.auth.id + ":" + tracker.id;
  const last = $app.store().get(key);
  if (last && Date.now() - last < 60 * 1000) throw new ApiError(429, "You just sent one. Give it a minute.");
  $app.store().set(key, Date.now());

  const devices = u.pushToUsers($app, [tracker.id], {
    type: "nudge",
    kind: kind,
    fromId: e.auth.id, // "from" is reserved by FCM
    fromName: u.displayName(e.auth),
  });
  return e.json(200, { ok: true, devices: devices });
}, $apis.requireAuth("users"));

// ---------------------------------------------------------------------------
// POST /api/mood/observers/remove { id } -> tracker removes an observer
// ---------------------------------------------------------------------------
routerAdd("POST", "/api/mood/observers/remove", (e) => {
  const u = require(`${__hooks}/utils.js`);
  const id = String(e.requestInfo().body.id || "");
  const me = $app.findRecordById("users", e.auth.id);
  me.set("observers", u.toArr(me.getStringSlice("observers")).filter((o) => o !== id));
  $app.save(me);
  return e.json(200, { ok: true });
}, $apis.requireAuth("users"));
