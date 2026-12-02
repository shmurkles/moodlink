/// <reference path="../pb_data/types.d.ts" />

// Redesign: 6 color moods (no scores) + optional sub-mood / body tags.
// Keep in sync with pb_hooks/utils.js and android Mood.kt.
const MOODS = ["bright", "calm", "low", "anxious", "irritable", "drained"];
const TAGS = [
  // bright
  "giddy", "flirty", "affectionate", "horny", "playful", "confident", "energized",
  // calm
  "content", "relaxed", "cozy", "focused", "grounded",
  // low
  "sad", "lonely", "longing", "tearful", "hopeless", "unmotivated", "numb",
  // anxious
  "on_edge", "overwhelmed", "out_of_control", "insecure", "rejected", "panicky",
  // irritable
  "frustrated", "snappy", "angry", "impatient", "touchy", "annoyed",
  // drained
  "tired", "foggy", "unfocused", "sleepy", "achey",
  // body
  "cramps", "bloating", "breast_tender", "headache", "cravings", "poor_sleep", "low_libido",
];

// old 9-mood key -> [new mood, tag to keep the nuance]
const OLD = {
  joyful: ["bright", ""],
  content: ["calm", "content"],
  calm: ["calm", ""],
  tired: ["drained", "tired"],
  meh: ["calm", ""],
  anxious: ["anxious", ""],
  frustrated: ["irritable", "frustrated"],
  sad: ["low", "sad"],
  overwhelmed: ["anxious", "overwhelmed"],
};

migrate((app) => {
  const c = app.findCollectionByNameOrId("mood_entries");
  const mood = c.fields.getByName("mood");

  // 1) allow old + new values while converting, add tags field
  mood.values = MOODS.concat(Object.keys(OLD));
  c.fields.add(new SelectField({ name: "tags", values: TAGS, maxSelect: 12 }));
  app.save(c);

  // 2) convert existing rows
  for (const oldKey of Object.keys(OLD)) {
    const [newMood, tag] = OLD[oldKey];
    app.db()
      .newQuery("UPDATE mood_entries SET mood = {:m}, tags = {:t} WHERE mood = {:o}")
      .bind({ m: newMood, t: tag ? JSON.stringify([tag]) : "[]", o: oldKey })
      .execute();
  }

  // 3) only new values from now on; owner may edit tags/note of an entry (not mood/user/time)
  mood.values = MOODS;
  c.updateRule = "user = @request.auth.id && @request.body.mood:isset = false && @request.body.user:isset = false";
  app.save(c);
}, (app) => {
  const c = app.findCollectionByNameOrId("mood_entries");
  c.fields.removeByName("tags");
  c.updateRule = null;
  app.save(c);
});
