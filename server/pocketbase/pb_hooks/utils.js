// Shared logic for pb_hooks. PocketBase runs each hook handler in an isolated
// context, so handlers must `require()` this file instead of using top-level code.

// Valence per mood: +2 great ... -2 rough. Keep in sync with the migration + Android Mood enum.
const MOODS = {
  joyful: 2,
  content: 1,
  calm: 1,
  tired: 0,
  meh: 0,
  anxious: -1,
  frustrated: -1,
  sad: -2,
  overwhelmed: -2,
};

// A mood stays in effect until the tracker changes it. Time is only "unlogged"
// before their very first check-in. (The app nudges them after 4h without an update.)
const DAY_MS = 24 * 60 * 60 * 1000;
// Time-weighted day score at or below this is a "bad day".
const BAD_DAY_SCORE = -0.75;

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
  return { mood: r.getString("mood"), note: r.getString("note"), at: pbDate(ms(r, "created")) };
}

/**
 * Monthly stats for one tracker.
 *  - totals:  minutes spent in each mood (pie/donut chart)
 *  - days:    per-day time-weighted score + check-in count (calendar heatmap)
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
    "mood_entries",
    "user = {:u} && created < {:from}",
    "-created",
    1,
    0,
    { u: tracker.id, from: pbDate(monthStart) },
  ));
  const inMonth = toArr(app.findRecordsByFilter(
    "mood_entries",
    "user = {:u} && created >= {:from} && created < {:to}",
    "created",
    10000,
    0,
    { u: tracker.id, from: pbDate(monthStart), to: pbDate(monthEnd) },
  ));
  const entries = before.concat(inMonth);

  const totals = {};
  Object.keys(MOODS).forEach((k) => (totals[k] = 0));
  const days = [];
  for (let i = 0; i < nDays; i++) days.push({ weighted: 0, logged: 0, checkins: 0, perMood: {} });

  for (let i = 0; i < entries.length; i++) {
    const mood = entries[i].getString("mood");
    if (!(mood in MOODS)) continue;
    const start = ms(entries[i], "created");
    const next = i + 1 < entries.length ? ms(entries[i + 1], "created") : nowMs;

    if (start >= monthStart && start < monthEnd) {
      days[Math.floor((start - monthStart) / DAY_MS)].checkins++;
    }

    let s = Math.max(start, monthStart);
    const e = Math.min(next, windowEnd);
    while (s < e) {
      const idx = Math.floor((s - monthStart) / DAY_MS);
      const segEnd = Math.min(e, monthStart + (idx + 1) * DAY_MS);
      const dur = segEnd - s;
      const d = days[idx];
      totals[mood] += dur;
      d.logged += dur;
      d.weighted += dur * MOODS[mood];
      d.perMood[mood] = (d.perMood[mood] || 0) + dur;
      s = segEnd;
    }
  }

  const toMin = (v) => Math.round(v / 60000);
  let loggedTotal = 0;
  const totalsMin = {};
  Object.keys(totals).forEach((k) => {
    totalsMin[k] = toMin(totals[k]);
    loggedTotal += totals[k];
  });

  let badDays = 0;
  const outDays = days.map((d, i) => {
    let dominant = null;
    let best = 0;
    Object.keys(d.perMood).forEach((k) => {
      if (d.perMood[k] > best) { best = d.perMood[k]; dominant = k; }
    });
    const score = d.logged > 0 ? Math.round((d.weighted / d.logged) * 100) / 100 : null;
    const bad = score !== null && score <= BAD_DAY_SCORE;
    if (bad) badDays++;
    return {
      date: y + "-" + String(m).padStart(2, "0") + "-" + String(i + 1).padStart(2, "0"),
      score: score,
      bad: bad,
      checkins: d.checkins,
      loggedMinutes: toMin(d.logged),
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
    badDays: badDays,
    badDayThreshold: BAD_DAY_SCORE,
    days: outDays,
    current: latestEntry(app, tracker.id),
  };
}

/** Called after a mood entry is created: push to every observer's devices via the push helper. */
function notifyObservers(app, entry) {
  const tracker = app.findRecordById("users", entry.getString("user"));
  const observers = toArr(tracker.getStringSlice("observers"));
  if (observers.length === 0) return;

  const tokens = [];
  observers.forEach((oid) => {
    const devs = app.findRecordsByFilter("devices", "user = {:u}", "", 20, 0, { u: oid });
    devs.forEach((d) => tokens.push(d.getString("token")));
  });
  if (tokens.length === 0) return;

  const res = $http.send({
    url: $os.getenv("PUSH_HELPER_URL") || "http://push:8080/notify",
    method: "POST",
    headers: {
      "content-type": "application/json",
      "x-push-secret": $os.getenv("PUSH_HELPER_SECRET") || "",
    },
    body: JSON.stringify({
      tokens: tokens,
      // FCM data values must be strings
      data: {
        type: "mood",
        tracker: tracker.id,
        trackerName: tracker.getString("name") || tracker.getString("email"),
        mood: entry.getString("mood"),
        note: entry.getString("note"),
        at: pbDate(ms(entry, "created")),
      },
    }),
    timeout: 10,
  });

  if (res.statusCode !== 200) {
    app.logger().warn("push helper failed", "status", res.statusCode);
    return;
  }
  // Clean up tokens FCM says are dead.
  const invalid = (res.json && res.json.invalid) || [];
  invalid.forEach((t) => {
    try { app.delete(app.findFirstRecordByFilter("devices", "token = {:t}", { t: t })); } catch (_) {}
  });
}

module.exports = { MOODS, toArr, pbDate, canView, currentMonth, latestEntry, computeStats, notifyObservers };
