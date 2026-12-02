/// <reference path="../pb_data/types.d.ts" />

// Keep in sync with pb_hooks/utils.js and the Android Mood enum.
const MOOD_KEYS = ["joyful", "content", "calm", "tired", "meh", "anxious", "frustrated", "sad", "overwhelmed"];

migrate((app) => {
  // ---- users: add role, observers, timezone; enable email one-time-code login
  const users = app.findCollectionByNameOrId("users");

  users.fields.add(new SelectField({ name: "role", values: ["tracker", "observer"], maxSelect: 1 }));
  // People allowed to see this tracker's moods. Only the tracker (or an invite redemption) changes it.
  users.fields.add(new RelationField({ name: "observers", collectionId: users.id, maxSelect: 50 }));
  // Minutes east of UTC, set by the tracker's phone; used to bucket days in stats.
  users.fields.add(new NumberField({ name: "tz_offset", onlyInt: true }));

  users.otp.enabled = true;
  users.otp.duration = 600;
  users.otp.length = 6;

  // You can see yourself, and trackers who list you as an observer.
  users.listRule = "id = @request.auth.id || observers.id ?= @request.auth.id";
  users.viewRule = users.listRule;
  users.updateRule = "id = @request.auth.id";
  app.save(users);

  // ---- mood entries: one row per mood change, only the tracker writes
  const moods = new Collection({
    type: "base",
    name: "mood_entries",
    listRule: "user = @request.auth.id || user.observers.id ?= @request.auth.id",
    viewRule: "user = @request.auth.id || user.observers.id ?= @request.auth.id",
    createRule: "@request.auth.role = 'tracker' && @request.body.user = @request.auth.id",
    updateRule: null,
    deleteRule: "user = @request.auth.id",
    fields: [
      { name: "user", type: "relation", required: true, collectionId: users.id, maxSelect: 1, cascadeDelete: true },
      { name: "mood", type: "select", required: true, maxSelect: 1, values: MOOD_KEYS },
      { name: "note", type: "text", max: 280 },
      { name: "created", type: "autodate", onCreate: true, onUpdate: false },
      { name: "updated", type: "autodate", onCreate: true, onUpdate: true },
    ],
    indexes: ["CREATE INDEX idx_mood_user_created ON mood_entries (user, created)"],
  });
  app.save(moods);

  // ---- invites: short codes a tracker hands to an observer (server-only access)
  const invites = new Collection({
    type: "base",
    name: "invites",
    fields: [
      { name: "code", type: "text", required: true, min: 6, max: 6 },
      { name: "tracker", type: "relation", required: true, collectionId: users.id, maxSelect: 1, cascadeDelete: true },
      { name: "expires", type: "date", required: true },
      { name: "created", type: "autodate", onCreate: true, onUpdate: false },
    ],
    indexes: ["CREATE UNIQUE INDEX idx_invites_code ON invites (code)"],
  });
  app.save(invites);

  // ---- devices: FCM tokens per user (server-only access, written via /api/mood/device)
  const devices = new Collection({
    type: "base",
    name: "devices",
    fields: [
      { name: "user", type: "relation", required: true, collectionId: users.id, maxSelect: 1, cascadeDelete: true },
      { name: "token", type: "text", required: true },
      { name: "updated", type: "autodate", onCreate: true, onUpdate: true },
    ],
    indexes: ["CREATE UNIQUE INDEX idx_devices_token ON devices (token)"],
  });
  app.save(devices);

  // ---- mail + app settings from env (change later in the admin UI or by editing .env and re-creating pb_data)
  const settings = app.settings();
  settings.meta.appName = $os.getenv("APP_NAME") || "Moodlink";
  settings.meta.appURL = $os.getenv("APP_URL") || "http://localhost:8090";
  settings.meta.senderName = settings.meta.appName;
  settings.meta.senderAddress = $os.getenv("MAIL_FROM") || "moodlink@example.com";
  const smtpHost = $os.getenv("SMTP_HOST");
  if (smtpHost) {
    settings.smtp.enabled = true;
    settings.smtp.host = smtpHost;
    settings.smtp.port = parseInt($os.getenv("SMTP_PORT") || "1025", 10);
    settings.smtp.username = $os.getenv("SMTP_USERNAME");
    settings.smtp.password = $os.getenv("SMTP_PASSWORD");
    settings.smtp.tls = $os.getenv("SMTP_TLS") === "true";
  }
  app.save(settings);
}, (app) => {
  for (const name of ["devices", "invites", "mood_entries"]) {
    try { app.delete(app.findCollectionByNameOrId(name)); } catch (_) {}
  }
  const users = app.findCollectionByNameOrId("users");
  users.fields.removeByName("role");
  users.fields.removeByName("observers");
  users.fields.removeByName("tz_offset");
  app.save(users);
});
