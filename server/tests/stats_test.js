// Runs pb_hooks/utils.js computeStats against a fake PocketBase app with hand-checked answers.
const path = require("path");
global.BadRequestError = class extends Error {};
const u = require(path.resolve(process.argv[2] || path.join(__dirname, "../pocketbase/pb_hooks/utils.js")));

const H = 3600e3;
const TZ = -300; // EST, minutes east of UTC
// local wall-clock -> UTC ms
const at = (y, mo, d, h) => Date.UTC(y, mo - 1, d, h) - TZ * 60000;

function fakeApp(entries) {
  const recs = entries.map(([ms, mood], i) => ({
    id: "e" + i,
    getString: (f) => (f === "mood" ? mood : f === "user" ? "T" : ""),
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
    [at(2026, 10, 31, 20), "sad"],       // carries into Nov 1 00:00-08:00 (8h)
    [at(2026, 11, 1, 8), "content"],     // 12h
    [at(2026, 11, 1, 20), "anxious"],    // Nov1 4h, Nov2 24h, Nov3 10h
    [at(2026, 11, 3, 10), "joyful"],     // rest of month, never changed
  ]);
  const s = u.computeStats(app, tracker, "2026-11", at(2026, 12, 2, 12));
  const d = (n) => s.days[n - 1];
  eq("A totals sad 8h", s.totalsMinutes.sad, 480);
  eq("A totals content 12h", s.totalsMinutes.content, 720);
  eq("A totals anxious 38h", s.totalsMinutes.anxious, 2280);
  eq("A totals joyful 662h", s.totalsMinutes.joyful, 39720);
  eq("A logged = whole month", s.loggedMinutes, 30 * 1440);
  eq("A unlogged 0", s.unloggedMinutes, 0);
  eq("A Nov1 score (-16+12-4)/24", d(1).score, -0.33);
  eq("A Nov1 not bad", d(1).bad, false);
  eq("A Nov1 dominant content", d(1).dominant, "content");
  eq("A Nov1 checkins 2 (Oct entry not counted)", d(1).checkins, 2);
  eq("A Nov2 all-day anxious = -1", d(2).score, -1);
  eq("A Nov2 bad", d(2).bad, true);
  eq("A Nov3 (-10+28)/24", d(3).score, 0.75);
  eq("A Nov30 joyful carries to end", [d(30).score, d(30).dominant], [2, "joyful"]);
  eq("A badDays 1", s.badDays, 1);
  eq("A 30 days", s.days.length, 30);
}

// ---- Scenario B: new tracker, first check-in mid-month, month in progress ----------
{
  const app = fakeApp([
    [at(2026, 12, 10, 18), "overwhelmed"],
    [at(2026, 12, 11, 6), "tired"],
  ]);
  const now = at(2026, 12, 12, 12);
  const s = u.computeStats(app, tracker, "2026-12", now);
  const d = (n) => s.days[n - 1];
  eq("B days before first check-in are empty", d(9).score, null);
  eq("B Dec10 6h overwhelmed -> -2, bad", [d(10).score, d(10).bad, d(10).loggedMinutes], [-2, true, 360]);
  eq("B Dec11 6h overwhelmed + 18h tired", d(11).score, -0.5);
  eq("B Dec12 tired until now (12h)", [d(12).score, d(12).loggedMinutes], [0, 720]);
  eq("B future days empty", d(13).score, null);
  eq("B unlogged = Dec1..first check-in", s.unloggedMinutes, (9 * 24 + 18) * 60);
  eq("B totals", [s.totalsMinutes.overwhelmed, s.totalsMinutes.tired], [12 * 60, 30 * 60]);
}

// ---- Scenario C: no check-ins at all this month, old mood still in effect ----------
{
  const app = fakeApp([[at(2026, 8, 1, 9), "calm"]]);
  const s = u.computeStats(app, tracker, "2026-11", at(2026, 12, 2, 0));
  eq("C months-old mood fills whole month", [s.totalsMinutes.calm, s.unloggedMinutes, s.badDays], [30 * 1440, 0, 0]);
}

// ---- Scenario D: month before any data ---------------------------------------------
{
  const app = fakeApp([[at(2026, 12, 1, 9), "calm"]]);
  const s = u.computeStats(app, tracker, "2026-10", at(2026, 12, 2, 0));
  eq("D earlier month all unlogged", [s.loggedMinutes, s.unloggedMinutes, s.days[0].score], [0, 31 * 1440, null]);
}

// ---- bad input
try { u.computeStats(fakeApp([]), tracker, "2026-13", Date.now()); eq("bad month throws", false, true); }
catch (e) { eq("bad month throws", e instanceof BadRequestError, true); }

console.log(fails ? `\n${fails} FAILED` : "\nALL PASSED");
process.exit(fails ? 1 : 0);
