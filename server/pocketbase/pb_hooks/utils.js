// Shared logic for pb_hooks. PocketBase runs each hook handler in an isolated
// context, so handlers must `require()` this file instead of using top-level code.

// Six color moods, no scores. Keep in sync with the migration + Android Mood.kt.
const MOODS = ["bright", "calm", "low", "anxious", "irritable", "drained"];

// A mood stays in effect until the tracker changes it. Time is only "unlogged"
// before their very first check-in. (The app nudges them after 4h without an update.)
const DAY_MS = 24 * 60 * 60 * 1000;

function toArr(goSlice) {
  const out = [];
  if (!goSlice) return out;
  for (let i = 0; i < goSlice.length; i++) out.push(goSlice[i]);
  return out;
}

function ms(record, field) {
  return record.getDateTime(field).time().unixMilli();
}

// PocketBase datetime format used in filters: "2026-12-01 00:00:00.000Z"
function pbDate(msValue) {
  return new Date(msValue).toISOString().replace("T", " ");
}

function tagsOf(record) {
  return toArr(record.getStringSlice("tags"));
}

function canView(auth, tracker) {
  if (!auth) return false;
  if (auth.id === tracker.id) return true;
  return toArr(tracker.getStringSlice("observers")).indexOf(auth.id) >= 0;
}

function currentMonth(tzOffsetMin, nowMs) {
  const d = new Date(nowMs + tzOffsetMin * 60000);
  return d.getUTCFullYear() + "-" + String(d.getUTCMonth() + 1).padStart(2, "0");
}

function latestEntry(app, trackerId) {
  const rows = app.findRecordsByFilter("mood_entries", "user = {:u}", "-created", 1, 0, { u: trackerId });
  if (!rows || rows.length === 0) return null;
  const r = rows[0];
  return { id: r.id, mood: r.getString("mood"), tags: tagsOf(r), note: r.getString("note"), at: pbDate(ms(r, "created")) };
}

/**
 * Monthly stats for one tracker.
 *  - totalsMinutes: minutes in each color mood (month donut)
 *  - days[]:        minutes per mood for each day (calendar color bands; the app groups weeks itself)
 *  - tagCounts:     how often each tag was used on check-ins this month
 */
function computeStats(app, tracker, monthStr, nowMs) {
  const tz = tracker.getInt("tz_offset"); // minutes east of UTC
  const parts = String(monthStr).split("-");
  const y = parseInt(parts[0], 10);
  const m = parseInt(parts[1], 10);
  if (!y || !m || m < 1 || m > 12) throw new BadRequestError("month must be YYYY-MM");

  const monthStart = Date.UTC(y, m - 1, 1) - tz * 60000;
  const monthEnd = Date.UTC(y, m, 1) - tz * 60000;
  const windowEnd = Math.min(monthEnd, nowMs);
  const nDays = new Date(Date.UTC(y, m, 0)).getUTCDate();

  // The mood in effect when the month started (however old) carries over into it.
  const before = toArr(app.findRecordsByFilter(
    "mood_entries", "user = {:u} && created < {:from}", "-created", 1, 0,
    { u: tracker.id, from: pbDate(monthStart) },
  ));
  const inMonth = toArr(app.findRecordsByFilter(
    "mood_entries", "user = {:u} && created >= {:from} && created < {:to}", "created", 10000, 0,
    { u: tracker.id, from: pbDate(monthStart), to: pbDate(monthEnd) },
  ));
  const entries = before.concat(inMonth);

  const totals = {};
  MOODS.forEach((k) => (totals[k] = 0));
  const tagCounts = {};
  const tagMs = {}; // time each tag was on the active mood
  const days = [];
  for (let i = 0; i < nDays; i++) days.push({ logged: 0, checkins: 0, perMood: {} });

  for (let i = 0; i < entries.length; i++) {
    const mood = entries[i].getString("mood");
    if (MOODS.indexOf(mood) < 0) continue;
    const start = ms(entries[i], "created");
    const next = i + 1 < entries.length ? ms(entries[i + 1], "created") : nowMs;

    if (start >= monthStart && start < monthEnd) {
      days[Math.floor((start - monthStart) / DAY_MS)].checkins++;
      tagsOf(entries[i]).forEach((t) => (tagCounts[t] = (tagCounts[t] || 0) + 1));
    }

    let s = Math.max(start, monthStart);
    const e = Math.min(next, windowEnd);
    if (s < e) tagsOf(entries[i]).forEach((t) => (tagMs[t] = (tagMs[t] || 0) + (e - s)));
    while (s < e) {
      const idx = Math.floor((s - monthStart) / DAY_MS);
      const segEnd = Math.min(e, monthStart + (idx + 1) * DAY_MS);
      const dur = segEnd - s;
      totals[mood] += dur;
      days[idx].logged += dur;
      days[idx].perMood[mood] = (days[idx].perMood[mood] || 0) + dur;
      s = segEnd;
    }
  }

  const toMin = (v) => Math.round(v / 60000);
  let loggedTotal = 0;
  const totalsMin = {};
  MOODS.forEach((k) => {
    totalsMin[k] = toMin(totals[k]);
    loggedTotal += totals[k];
  });

  const outDays = days.map((d, i) => {
    let dominant = null;
    let best = 0;
    const perMoodMin = {};
    Object.keys(d.perMood).forEach((k) => {
      perMoodMin[k] = toMin(d.perMood[k]);
      if (d.perMood[k] > best) { best = d.perMood[k]; dominant = k; }
    });
    return {
      date: y + "-" + String(m).padStart(2, "0") + "-" + String(i + 1).padStart(2, "0"),
      perMoodMinutes: perMoodMin,
      loggedMinutes: toMin(d.logged),
      checkins: d.checkins,
      dominant: dominant,
    };
  });

  const elapsed = Math.max(0, windowEnd - monthStart);
  return {
    tracker: { id: tracker.id, name: tracker.getString("name") || tracker.getString("email") },
    month: y + "-" + String(m).padStart(2, "0"),
    totalsMinutes: totalsMin,
    loggedMinutes: toMin(loggedTotal),
    unloggedMinutes: toMin(Math.max(0, elapsed - loggedTotal)),
    tagCounts: tagCounts,
    tagMinutes: Object.keys(tagMs).reduce((o, k) => { o[k] = toMin(tagMs[k]); return o; }, {}),
    days: outDays,
    current: latestEntry(app, tracker.id),
  };
}

/** Names shown in the app, widgets and pushes: never the email. The tracker is "kitten", observers are "daddy". */
function displayName(user) {
  return user.getString("role") === "observer" ? "daddy" : "kitten";
}

/** Send a data push to every registered device of the given users. Returns number of devices targeted. */
function pushToUsers(app, userIds, data) {
  const tokens = [];
  userIds.forEach((uid) => {
    const devs = app.findRecordsByFilter("devices", "user = {:u}", "", 20, 0, { u: uid });
    devs.forEach((d) => tokens.push(d.getString("token")));
  });
  if (tokens.length === 0) return 0;

  // FCM data values must be strings
  const strData = {};
  Object.keys(data).forEach((k) => (strData[k] = String(data[k] == null ? "" : data[k])));

  const res = $http.send({
    url: $os.getenv("PUSH_HELPER_URL") || "http://push:8080/notify",
    method: "POST",
    headers: {
      "content-type": "application/json",
      "x-push-secret": $os.getenv("PUSH_HELPER_SECRET") || "",
    },
    body: JSON.stringify({ tokens: tokens, data: strData }),
    timeout: 10,
  });

  if (res.statusCode !== 200) {
    app.logger().warn("push helper failed", "status", res.statusCode);
    return tokens.length;
  }
  // Clean up tokens FCM says are dead.
  const invalid = (res.json && res.json.invalid) || [];
  invalid.forEach((t) => {
    try { app.delete(app.findFirstRecordByFilter("devices", "token = {:t}", { t: t })); } catch (_) {}
  });
  return tokens.length;
}

/** Called after a mood entry is created/edited: push to every observer's devices. */
function notifyObservers(app, entry) {
  const tracker = app.findRecordById("users", entry.getString("user"));
  const observers = toArr(tracker.getStringSlice("observers"));
  if (observers.length === 0) return;
  pushToUsers(app, observers, {
    type: "mood",
    tracker: tracker.id,
    trackerName: displayName(tracker),
    mood: entry.getString("mood"),
    tags: tagsOf(entry).join(","),
    note: entry.getString("note"),
    at: pbDate(ms(entry, "created")),
  });
}

const NUDGE_KINDS = ["update"]; // the app only asks for mood updates

module.exports = {
  MOODS, NUDGE_KINDS, toArr, pbDate, canView, currentMonth, latestEntry, computeStats,
  displayName, pushToUsers, notifyObservers,
};
