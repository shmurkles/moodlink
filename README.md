# Moodlink

One person **tracks** their mood from a home-screen widget. People they invite **observe** it: they see the
current mood on their own widget, can ask for a mood update, and get monthly patterns (time in each mood, sub-mood
and body symptom, as timelines, weekly donuts and a calendar).

```
Tracker phone ──(log mood)──► PocketBase (homelab) ──► push helper ──► FCM ──► Observer phone(s) → widget redraw
                                   ▲
Observer app ──(stats, reminders)──┘          via Cloudflare Tunnel (HTTPS, no open ports)
```

## Moods

Six color moods, one tap to set. There are **no scores**, because moods aren't on a scale.

| Mood | Color | Optional sub-mood tags |
|---|---|---|
| Bright | `#FFB300` amber | giddy, flirty, affectionate, playful, confident, energized |
| Calm | `#43A047` green | content, relaxed, cozy, focused, grounded |
| Low | `#1E88E5` blue | sad, lonely, longing, tearful, hopeless, unmotivated, flat / numb |
| Anxious | `#8E24AA` purple | on edge, overwhelmed, out of control, insecure, rejection-sensitive, panicky |
| Irritable | `#E53935` red | frustrated, snappy, angry, impatient, touchy, everyone's annoying |
| Drained | `#90A4AE` blue-grey | tired, foggy, can't focus, sleepy, achey |

**Body** tags, separate from mood: nausea, cramping, bloating, headaches, horny. A "+ custom" chip at the end of
the Body row opens a free-text note.

On the widget, tapping a tile logs the mood right away. A card in that mood's color comes up at once with a moving
bar while it saves, then reads "<Mood> logged" with an **Add a secondary mood?** button (opens the app on that mood
to add sub-moods/body tags to the same entry) and **Dismiss** below it. If the save fails it says so and a tap
retries. The card clears itself after 30 minutes or when the app is opened. Tapping the mood that's already set (or
the widget's border) just opens the app.

In the app, every open starts empty: nothing is selected and no sub-moods, body tags or note are kept from last time.
The tiles, tags and note are a draft until you press **Submit**, and each Submit logs a new entry. The button then
reads "Submitted" until something changes. Until a mood is picked the background is the last-24-hour average color;
picking one blends it to that mood over a second. The screen fades in top to bottom on open.

## Look

Both roles share one design. The background is soft bands of color rising up the screen: the selected mood's
color, or the last-24-hour average until something is picked (for an observer, the tracker's current mood).
Buttons, links and chips use that 24-hour average, darkened when it's too light to read, or charcoal before anything
is logged. Tiles, panels and buttons are flat rounded shapes with a soft 2dp shadow, and the selected mood tile has
a darker edge that slowly breathes.

The launcher icon is the same wave bands, in whichever of seven colors (the six moods, or charcoal before anything is
logged) is closest to the 24-hour color. Android can't recolor an icon, so the manifest has one launcher alias per
color and `IconSwitcher.kt` enables the closest one each time the app goes to the background. Some launchers drop
the home-screen shortcut when it switches; the app drawer always has it. The observer screen shows the tracker's mood on a white card with a mood-colored
strip, a tinted **Reminder** panel, and a **Stats** button.

To change the set, edit these together: a new migration in `server/pocketbase/pb_migrations/` (allowed values),
`MOODS` in `server/pocketbase/pb_hooks/utils.js`, and `android/.../Mood.kt`.

## Names

Emails are never shown. Everywhere a name appears (the observer's card and reminder text, stats titles, widget and
reminder pushes) the tracker is **kitten** and an observer is **daddy**. The login-code email opens with "Hello
kitten," or "Hello daddy," by role (`displayName` in `pb_hooks/utils.js`, and the `onMailerRecordOTPSend` hook).

## Staying signed in

Login is by emailed code, once per phone. The app renews its session every time it opens, and the tracker's
background worker renews it at least every 12 hours, so the session (PocketBase's default is 7 days) never runs out
in normal use. If the server rejects a session anyway (it was revoked, or the phone was off for weeks), the app goes
back to the login screen instead of failing quietly. Each account is either a tracker or an observer, and stays that
way.

## Reminders

An observer's screen has a **Reminder** card with one button, "Send a reminder". It sends the tracker a notification,
"<name> would love a mood update", which opens the app when tapped. It's limited to one per minute per observer.
Observers themselves never get visible notifications. When the tracker checks in, their phone gets a silent push that
only refreshes the home-screen widget. Reminders arrive only once Firebase is connected (see below).

## Widgets

Each role gets one widget, and the phone's widget picker only offers the one for your role: trackers get the
six-tile mood widget, observers get the widget showing the tracker's current mood (a mood-colored card with sub-moods,
body tags, note and time, and a **Send a reminder** button). Before you pick a role, or after logging out, neither is
offered.

Both widgets have the app's rising wave bands behind them, in the current mood's color. Widgets can't animate on
their own, so this is a short seamless loop of small pre-rendered frames (`widget/WidgetWaves.kt`) crossfaded by a
`ViewFlipper`, which only runs while the home screen is showing.

## How the stats work

- A mood **stays in effect until it's changed**, including across midnight and month boundaries. Time only counts
  as *unlogged* before the tracker's very first check-in.
- To keep it accurate, after **4 hours** without an update the tracker gets one check-in reminder notification
  (never between 22:00 and 08:00). There's no always-on notification. Change these with `STALE_MS` and
  `QUIET_START`/`QUIET_END` in `notify/MoodNotifier.kt`.
- Three views switch every chart on the page:
  - **Moods:** time in each of the six moods.
  - **Details:** time in each sub-mood. A check-in with several sub-moods splits its time evenly. Sub-moods are shades
    of their mood's color, so you can tell which mood they belong to. Time with no sub-mood picked is one grey
    "No detail" slice.
  - **Body:** time with each symptom, split by the mood it came with. Each symptom is a shade of that mood's color,
    the same way sub-moods are.
- At the top, a **timeline** and summary for the month (by day). Tap a week donut to switch it to that week (by day),
  or a calendar day for that day (by hour). "Back to <month>" (or tapping it again) goes back.
- Then **week by week** (one small donut per Monday–Sunday week) and a **calendar** where each day reads like a
  vertical clock: 12am at the top, midnight at the bottom, colored in the order things happened.
- The app computes these from the raw check-ins. The server's `/api/mood/stats` route is still there for other
  clients.
- The stats math has a hand-checked test with a fake month (`node server/tests/stats_test.js`): carry-over from the
  previous month, partial days, days before the first check-in, future days, and tag counts.
- Days are grouped in the tracker's timezone (the tracker's phone sends its UTC offset).
- Only the tracker can create entries. Observers can only read, and only for trackers who invited them. This is
  enforced by PocketBase API rules, not by the app.

## Layout

```
server/
  docker-compose.yml        pocketbase + push helper (+ mailpit dev profile, + cloudflared tunnel profile)
  .env.example
  pocketbase/
    Dockerfile              downloads PocketBase (amd64/arm64)
    pb_migrations/          collections, API rules, email-code login, SMTP from env
    pb_hooks/main.pb.js     routes: stats, watching, invite, redeem, nudge, device, remove observer; push-on-create
    pb_hooks/utils.js       stats math + push call
  push-helper/              Node + firebase-admin; DRY RUN until a key is provided
android/                    Kotlin, Compose, Glance widgets (tracker 2x3, observer 2x2)
```

## Run the server (on the homelab)

```bash
cd server
cp .env.example .env            # set PUSH_HELPER_SECRET to a long random string
docker compose --profile dev up -d --build
docker compose exec pocketbase /pb/pocketbase superuser upsert you@example.com 'a-strong-password' --dir=/pb/pb_data
```

- Admin UI: `http://<homelab-ip>:8090/_/`
- Dev inbox for login codes: `http://<homelab-ip>:8025` (mailpit)
- Push helper logs `[dry-run] would push…`: `docker compose logs -f push`

## Build the app

Open `android/` in Android Studio. Put your server's public URL in `android/local.properties`, which isn't
committed:

```
moodlink.server=https://mood.yourdomain.com
```

It's pre-filled on the login screen and can be edited there. To build from the command line, run
`./gradlew assembleDebug`. Use JDK 17–21: Android Studio's bundled JDK 25 is too new for Gradle 8.9.
Run it on two phones or emulators: sign one in as **tracker**, tap *Invite an observer*, and enter the code on the
other phone signed in as **observer**. Long-press the home screen → Widgets → Moodlink.

Without Firebase the observer widget still refreshes every 30 minutes and whenever the app is opened.

## Sending the app to phones

For a couple of people the simplest route is a signed APK sent by hand (message, email, Drive) and installed over
the old one for updates:

```powershell
.elease.ps1
```

It bumps `android/version.properties` (Android only installs a higher `versionCode` over the old app), builds a
release APK signed with the release key, and puts it in `releases/moodlink-<version>.apk`. Commit
`version.properties` afterwards.

- **The release key** is `android/signing/moodlink-release.jks` plus `keystore.properties` (its passwords). Both are
  git-ignored. **Back up that folder privately.** Every update has to be signed with this key, or phones refuse to
  install it over the existing app (the only way out is uninstalling, which just means logging in again; moods are
  on the server).
- **On each phone, the first time:** open the APK, allow "install unknown apps" for the app you opened it from, and
  if Play Protect warns about an unknown developer, choose *More details → Install anyway*. Open the app once so it
  registers for reminders.
- Debug builds (`gradlew assembleDebug`, the emulators) use a different key, so a release APK won't install over a
  debug one without uninstalling first.

---

## Connections to make later

### 1. Real email (login codes)
Choose an SMTP relay, for example Resend (free tier), Brevo, or a Gmail app password. Then either fill in the
`SMTP_*` values in `.env` **before the first start**, or change them later in Admin UI → Settings → Mail settings.
After that, drop `--profile dev`.

### 2. Cloudflare Tunnel (public HTTPS)
1. Put a domain on Cloudflare (free plan).
2. Zero Trust → Networks → Tunnels → Create tunnel (Cloudflared) → copy the token into `TUNNEL_TOKEN`.
3. Add a public hostname, `mood.yourdomain.com` → `http://pocketbase:8090`.
4. `docker compose --profile tunnel up -d`
5. Set `APP_URL` and the app's `DEFAULT_SERVER` to `https://mood.yourdomain.com`. Remove the `8090:8090` port
   mapping and set `usesCleartextTraffic="false"` in the manifest.
6. Recommended: put a Cloudflare Access policy on `mood.yourdomain.com/_/*` so the admin UI isn't public.

### 3. Firebase Cloud Messaging (reminders + instant widget updates)
FCM is free, and the Spark plan (no card) is enough. The code is already in place. It needs two files from your
Firebase project:
1. At https://console.firebase.google.com create a project (Google Analytics isn't needed), then add an
   **Android app** with package name `app.moodlink`.
2. Download `google-services.json` into `android/app/`. The build turns the Firebase plugin on by itself when that
   file exists, and the file is git-ignored.
3. Project settings → Service accounts → **Generate new private key**. Copy that JSON to the homelab as
   `server/secrets/firebase-service-account.json`. Keep it private: it can send pushes as your project.
4. On the homelab, run `docker compose restart push`. The log should say `FCM enabled`.
5. Rebuild and reinstall the app on both phones, and open it once on each so it registers for pushes.

## Known gaps / next steps
- Check-ins from the widget while offline aren't queued: the widget says "Couldn't save" and a tap retries.
- An observer widget follows one tracker (the first, or the last one added).
- No year view yet. The `/api/mood/stats` route works per month, and a GitHub-style 12-month strip would loop over months.
- Daylight-saving changes inside a month shift day boundaries by an hour (fixed offset per tracker).
- Back up `server/pb_data/` (SQLite) regularly.
