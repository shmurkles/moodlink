/// <reference path="../pb_data/types.d.ts" />

// Body tags are now: nausea, cramping, bloating, headaches.
// Adds "nausea". The retired body tags stay valid so any old entries that used them still save.
migrate((app) => {
  const c = app.findCollectionByNameOrId("mood_entries");
  const tags = c.fields.getByName("tags");
  if (tags.values.indexOf("nausea") < 0) tags.values = tags.values.concat(["nausea"]);
  app.save(c);
}, (app) => {
  const c = app.findCollectionByNameOrId("mood_entries");
  const tags = c.fields.getByName("tags");
  tags.values = tags.values.filter((v) => v !== "nausea");
  app.save(c);
});
