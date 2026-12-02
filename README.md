# Moodlink

One person **tracks** their mood from a home-screen widget. People they invite **observe** it: they see the
current mood on their own widget and get monthly patterns (a time-in-mood donut chart and a calendar heatmap that
flags bad days).

```
Tracker phone ──(log mood)──► PocketBase (homelab) ──► push helper ──► FCM ──► Observer phone(s) → widget redraw
                                   ▲
Observer app ──(stats, current)────┘          via Cloudflare Tunnel (HTTPS, no open ports)
```

## Moods

Nine moods in a 3×3 grid, from good to rough. Each has a valence score used for the day heatmap:

| | | |
|---|---|---|
| 😄 Joyful +2 | 🙂 Content +1 | 😌 Calm +1 |
| 😴 Tired 0 | 😐 Meh 0 | 😟 Anxious −1 |
| 😤 Frustrated −1 | 😢 Sad −2 | 😩 Overwhelmed −2 |

There's an optional note (up to 280 characters). To change the set, edit all three places together:
`server/pocketbase/pb_migrations/*` (allowed values), `server/pocketbase/pb_hooks/utils.js` (valence), and
`android/.../Mood.kt`.

## How the stats work

- A mood **stays in effect until it's changed**, including across midnight and month boundaries. Time only counts
  as *unlogged* before the tracker's very first check-in.
- To keep it accurate, the tracker's phone shows a **persistent "current mood" notification** (like AccuBattery's).
  Tapping it opens the app. After **4 hours** without an update it changes to a reminder, and one alerting nudge is
  sent, but never between 22:00 and 08:00. Swiping it away just brings it back. Change these with `STALE_MS` and
  `QUIET_START`/`QUIET_END` in `notify/MoodNotifier.kt`.
- The **donut chart** shows the share of logged time spent in each mood, plus a positive / neutral / difficult split.
- The **heatmap** colours each day by its time-weighted average valence, from −2 to +2. A day scoring **≤ −0.75 is a
  bad day** and gets a dark outline (`BAD_DAY_SCORE`). Tap a day to see its main mood and number of check-ins.
- The stats math has a hand-checked test with a fake month: carry-over from the previous month, partial days, days
  before the first check-in, future days, and bad-day flags.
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
    pb_hooks/main.pb.js     routes: stats, watching, invite, redeem, device, remove observer; push-on-create
    pb_hooks/utils.js       stats math + push call
  push-helper/              Node + firebase-admin; DRY RUN until a key is provided
android/                    Kotlin, Compose, Glance widgets (tracker 3x3, observer 2x2)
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

### 3. Firebase Cloud Messaging (instant widget updates)
FCM is free, and the Spark plan (no card) is enough.
1. Create a Firebase project and add an Android app with package `app.moodlink`.
2. Download `google-services.json` to `android/app/`.
3. Uncomment the `com.google.gms.google-services` plugin in **both** `android/build.gradle.kts` and
   `android/app/build.gradle.kts`.
4. Firebase console → Project settings → Service accounts → Generate new private key. Save it on the homelab as
   `server/secrets/firebase-service-account.json`.
5. `docker compose restart push`. The log should say `FCM enabled`.

## Known gaps / next steps
- Check-ins made from the widget while offline are dropped (there's a TODO to queue them with WorkManager).
- An observer widget follows one tracker (the first, or the last one added).
- No year view yet. The `/api/mood/stats` route works per month, and a GitHub-style 12-month strip would loop over months.
- Daylight-saving changes inside a month shift day boundaries by an hour (fixed offset per tracker).
- Back up `server/pb_data/` (SQLite) regularly.
