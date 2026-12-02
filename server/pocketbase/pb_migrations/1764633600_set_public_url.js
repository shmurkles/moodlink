/// <reference path="../pb_data/types.d.ts" />

// Point PocketBase at its public address (used in emails and the dashboard).
// Runs once; later changes go through Admin UI -> Settings -> Application.
migrate((app) => {
  const settings = app.settings();
  settings.meta.appURL = $os.getenv("APP_URL") || "http://localhost:8090";
  app.save(settings);
}, (app) => {
  const settings = app.settings();
  settings.meta.appURL = "http://localhost:8090";
  app.save(settings);
});
