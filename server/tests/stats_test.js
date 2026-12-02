// Runs pb_hooks/utils.js computeStats against a fake PocketBase app with hand-checked answers.
//   node server/tests/stats_test.js
const path = require("path");
global.BadRequestError = class extends Error {};
const u = require(path.resolve(process.argv[2] || path.join(__dirname, "../pocketbase/pb_hooks/utils.js")));

const TZ = -300; // EST, minutes east of UTC
// local wall-clock -> UTC ms
const at = (y, mo, d, h) => Date.UTC(y, mo - 1, d, h) - TZ * 60000;

function fakeApp(entries) {
  const recs = entries.map(([ms, mood, tags], i) => ({
    id: "e" + i,
    getString: (f) => (f === "mood" ? mood : f === "user" ? "T" : ""),
    getStringSlice: (f) => (f === "tags" ? tags || [] : []),
    getDateTime: () => ({ time: () => ({ unixMilli: () => ms }) }),
    _ms: ms,
  }));
  const parse = (s) => Date.parse(s.replace(" ", "T"));
  return {
    findRecordsByFilter(col, filter, sort, limit, offset, p) {
      let r = recs.slice();
      if (filter.includes("created >=")) r = r.filter((x) => x._ms >= parse(p.from));
      if (filter.includes("created < {:to}")) r = r.filter((x) => x._ms < parse(p.to));
      else if (filter.includes("created < {:from}")) r = r.filter((x) => x._ms < parse(p.from));
      r.sort((a, b) => (sort === "-created" ? b._ms - a._ms : a._ms - b._ms));
      return limit ? r.slice(0, limit) : r;
    },
  };
}
const tracker = { id: "T", getInt: () => TZ, getString: (f) => (f === "name" ? "Tester" : "") };

let fails = 0;
const eq = (label, got, want) => {
  const ok = JSON.stringify(got) === JSON.stringify(want);
  if (!ok) fails++;
  console.log((ok ? "PASS " : "FAIL ") + label + (ok ? "" : `  got=${JSON.stringify(got)} want=${JSON.stringify(want)}`));
};

// ---- Scenario A: full past month, mood carried over from October -------------------
{
  const app = fakeApp([
    [at(2026, 10, 31, 20), "low", ["sad"]],               // carries into Nov 1 00:00-08:00 (8h)
    [at(2026, 11, 1, 8), "calm", ["cozy"]],               // 12h
    [at(2026, 11, 1, 20), "anxious", ["overwhelmed", "cramps"]], // Nov1 4h, Nov2 24h, Nov3 10h
    [at(2026, 11, 3, 10), "bright", ["giddy", "cozy"]],   // rest of month, never changed
  ]);
  const s = u.computeStats(app, tracker, "2026-11", at(2026, 12, 2, 12));
  const d = (n) => s.days[n - 1];
  eq("A totals low 8h", s.totalsMinutes.low, 480);
  eq("A totals calm 12h", s.totalsMinutes.calm, 720);
  eq("A totals anxious 38h", s.totalsMinutes.anxious, 2280);
  eq("A totals bright 662h", s.totalsMinutes.bright, 39720);
  eq("A unused moods are 0", [s.totalsMinutes.irritable, s.totalsMinutes.drained], [0, 0]);
  eq("A logged = whole month", s.loggedMinutes, 30 * 1440);
  eq("A unlogged 0", s.unloggedMinutes, 0);
  eq("A Nov1 bands: low 8h, calm 12h, anxious 4h", d(1).perMoodMinutes, { low: 480, calm: 720, anxious: 240 });
  eq("A Nov1 dominant calm", d(1).dominant, "calm");
  eq("A Nov1 checkins 2 (Oct entry not counted)", d(1).checkins, 2);
  eq("A Nov2 all anxious", d(2).perMoodMinutes, { anxious: 1440 });
  eq("A Nov3 anxious 10h + bright 14h", d(3).perMoodMinutes, { anxious: 600, bright: 840 });
  eq("A Nov30 bright carries to end", [d(30).perMoodMinutes, d(30).dominant], [{ bright: 1440 }, "bright"]);
  eq("A tag counts (Oct 'sad' excluded)", s.tagCounts, { cozy: 2, overwhelmed: 1, cramps: 1, giddy: 1 });
  // time per tag: sad 8h (carried in), cozy 12h + 662h, overwhelmed/cramps 38h, giddy 662h
  eq("A tag minutes", s.tagMinutes, { sad: 480, cozy: 720 + 39720, overwhelmed: 2280, cramps: 2280, giddy: 39720 });
  eq("A no scores in output", ["score", "bad"].some((k) => k in d(1)) || "badDays" in s, false);
  eq("A 30 days", s.days.length, 30);
}

// ---- Scenario B: new tracker, first check-in mid-month, month in progress ----------
{
  const app = fakeApp([
    [at(2026, 12, 10, 18), "irritable"],
    [at(2026, 12, 11, 6), "drained", ["foggy"]],
  ]);
  const now = at(2026, 12, 12, 12);
  const s = u.computeStats(app, tracker, "2026-12", now);
  const d = (n) => s.days[n - 1];
  eq("B days before first check-in are empty", [d(9).loggedMinutes, d(9).dominant], [0, null]);
  eq("B Dec10 6h irritable", d(10).perMoodMinutes, { irritable: 360 });
  eq("B Dec11 6h irritable + 18h drained", d(11).perMoodMinutes, { irritable: 360, drained: 1080 });
  eq("B Dec12 drained until now (12h)", [d(12).perMoodMinutes, d(12).loggedMinutes], [{ drained: 720 }, 720]);
  eq("B future days empty", d(13).loggedMinutes, 0);
  eq("B unlogged = Dec1..first check-in", s.unloggedMinutes, (9 * 24 + 18) * 60);
  eq("B totals", [s.totalsMinutes.irritable, s.totalsMinutes.drained], [12 * 60, 30 * 60]);
  eq("B tag counts", s.tagCounts, { foggy: 1 });
}

// ---- Scenario C: no check-ins at all this month, old mood still in effect ----------
{
  const app = fakeApp([[at(2026, 8, 1, 9), "calm"]]);
  const s = u.computeStats(app, tracker, "2026-11", at(2026, 12, 2, 0));
  eq("C months-old mood fills whole month", [s.totalsMinutes.calm, s.unloggedMinutes], [30 * 1440, 0]);
}

// ---- Scenario D: month before any data ---------------------------------------------
{
  const app = fakeApp([[at(2026, 12, 1, 9), "calm"]]);
  const s = u.computeStats(app, tracker, "2026-10", at(2026, 12, 2, 0));
  eq("D earlier month all unlogged", [s.loggedMinutes, s.unloggedMinutes, s.days[0].loggedMinutes], [0, 31 * 1440, 0]);
}

// ---- Scenario E: stale old mood keys are ignored, not crashed on --------------------
{
  const app = fakeApp([[at(2026, 11, 1, 0), "joyful"]]);
  const s = u.computeStats(app, tracker, "2026-11", at(2026, 12, 2, 0));
  eq("E unknown mood ignored", s.loggedMinutes, 0);
}

// ---- bad input
try { u.computeStats(fakeApp([]), tracker, "2026-13", Date.now()); eq("bad month throws", false, true); }
catch (e) { eq("bad month throws", e instanceof BadRequestError, true); }

console.log(fails ? `\n${fails} FAILED` : "\nALL PASSED");
process.exit(fails ? 1 : 0);
