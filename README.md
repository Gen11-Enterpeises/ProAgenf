# Personal Accountability Guardian

A lightweight, native Android app that puts a short, honest check-in in front of
distracting apps (Instagram Reels, YouTube Shorts, or anything else you choose),
splits your time in them into useful vs. wasted, tutors you with AI during study
sessions, and backs up weekly/monthly reports to your own Google Drive — built
for low-RAM devices and designed to be transparent about exactly what it can and
can't do.

Built and tested against **Android 10 (API 29)** as the primary target (matching
a Realme C20, 2GB RAM), with a minimum supported version of **Android 8.0 (API 26)**
for broad compatibility.

## Phase 3: voice, lectures, ChatGPT handoff, Calendar

On top of everything below, Guardian now also has:

- **Voice in/out** — a 🎤 button in the AI Tutor screen uses the device's own
  on-device speech recognition (no cloud, no key) to turn your spoken question
  into text; a "Speak replies aloud" toggle reads answers back with on-device
  text-to-speech.
- **"Find me a lecture"** — ask (by voice or text) something like *"find me an
  English lecture on thermodynamics"* and Guardian searches YouTube, filters
  out non-English results, has AI re-rank what's left for teaching quality,
  and opens the best match directly — see **How "find me a lecture" works**
  below for the honest limits of the language filter. Videos opened this way
  get a longer "study session" (configurable, default 45 min) instead of the
  normal 5-minute entertainment cap.
- **"Explain what's on screen"** — long-press the floating companion for a
  quick menu, then **Explain what's on screen**: Guardian takes ONE
  screenshot (via Android's own screen-capture permission — see below), sends
  it to the AI with a "explain this as simply as possible" prompt, and
  delivers the answer as a notification (and speaks it, if voice replies are
  on). Useful mid-lecture when a frame on screen doesn't make sense.
- **Best-effort "ask ChatGPT"** — say or type *"ask ChatGPT about…"* and
  Guardian opens the real ChatGPT app and tries to type your question in and
  send it automatically. This is explicitly best-effort (see **About the
  ChatGPT handoff** below) — it's standard Android accessibility automation,
  the same category of thing screen readers and apps like Tasker's AutoInput
  use, but it has no knowledge of ChatGPT's actual internal layout, so it can
  silently fail if that app's UI changes. When it can't find an input field or
  a send button within a few seconds, it copies your question to the
  clipboard and tells you to paste it instead — you're never left with
  nothing.
- **Generalized "useful vs. wasted" classification** — this now defaults ON
  for *any* app you choose to monitor (not just YouTube), and Guardian will
  ask "do you need to see this right now?" when it notices you scrolling
  through something it just classified as likely entertainment. See **The one
  hard line: what Guardian will never read** below — this broadened default
  does not touch messaging or browser apps, ever.
- **Google Calendar (optional, off by default)** — a Settings toggle lets the
  AI Tutor see today's events (read-only context, e.g. "what do I have
  today?"), using the same Drive sign-in with one added, narrow scope
  (`calendar.events`) — never your whole calendar's settings or sharing.

### The one hard line: what Guardian will never read

Guardian was asked to read everything — WhatsApp, Instagram, Chrome, "every
app, no excuse." It deliberately does not, and this isn't a setting you can
turn on: **`Constants.NEVER_CLASSIFY_PACKAGES`** lists messaging apps
(WhatsApp, Messenger, Telegram, Signal, SMS, Gmail, Outlook) and browsers
(Chrome, Firefox, Opera, Samsung Internet, and others) plus the ChatGPT app
itself. For every package on that list:
- the on-screen-text read (title/content classification) never runs, full
  stop, in code, regardless of any stored preference;
- the classify toggle doesn't even appear in the app picker for them.

The reasoning is simple: those apps' screens can contain private messages,
one-time codes, and autofilled passwords — reading them indiscriminately
would turn Guardian into exactly the kind of surveillance tool it explicitly
isn't. Everything else Guardian reads is still only ever a short, probable
*title*, never a screenshot, and only in apps you've explicitly chosen to
monitor.

### How "find me a lecture" works (and its honest limits)

Guardian combines three signals to pick a video: YouTube's own search
relevance (biased toward English with `relevanceLanguage=en`), a strict local
filter that rejects any title/description written in a non-Latin script
(Hindi/Devanagari, Bengali, Tamil, and other major Indian scripts), and then
an AI re-rank of what's left, which also gets told to watch for "Hinglish"
titles — a Hindi lecture written in English letters ("Bhautik Vigyan Lecture
12"). **This last case is a genuine, unsolved gap**: no text-based check can
reliably tell a Hindi-audio lecture with an English-script title from a real
English lecture without actually listening to the audio, and YouTube's own
language metadata (`defaultAudioLanguage`) is often missing. When Guardian
can't be confident, it says so plainly in its reply rather than quietly
guessing — "heads up, I can't be fully certain this is English."

### About the ChatGPT handoff

Automating a different company's app's UI from the outside is inherently
fragile — Guardian has no access to ChatGPT's real internal view IDs (those
aren't public), so it searches generically for "something editable" and
"something that looks like a send button." This can break at any time if
that app changes its layout, with no warning beyond the fallback message.
This was built at your explicit request after being told it's not a reliable
approach — treat it as a convenience that sometimes saves a copy-paste, not
as a dependable feature.

### "Explain what's on screen" and the screen-capture permission

This feature uses Android's own `MediaProjection` screen-capture API — the
same mechanism any screen-recording app uses — for a single frame, not
continuous recording. Each time you use it, **Android itself** (not Guardian)
shows its own "Start recording or casting?" system dialog, which you must
tap every single time; this cannot be skipped, cached, or pre-approved by any
app, by OS design. The capture finishes in under a second and the permission
is released immediately afterward. On Android 14+ devices, Google further
requires a running foreground service of a specific type to request this at
all — Guardian doesn't declare one yet, so this feature currently only works
as originally built and tested, on Android 10–13 devices; it fails with a
clear message rather than crashing on newer OS versions.

## Phase 4: the "mini Jarvis for studies" loop

This round ties the nudge, voice, and your schedule together into one closed
loop, plus a guarded way to open other apps by name.

- **The scroll nudge now speaks, and reminds you of today's task.** When you
  get the "do you need to see this right now?" prompt, Guardian now always
  says it out loud (this one is independent of the "Speak replies aloud"
  toggle in the AI Tutor — a nudge you might not be looking at the screen for
  needs to be heard, not just read) and appends whatever's actually next on
  your plate: your next not-yet-finished Google Calendar event today, if
  Calendar is connected, otherwise your daily study-target note, otherwise a
  generic reminder. You can answer "yes"/"keep watching" or "no"/"get back to
  it" either by voice or by tapping the on-screen buttons — voice is a
  convenience, the buttons are always there as a fallback if recognition
  misses.
- **"Yes" grants exactly 5 minutes, then Guardian closes the app and redirects
  you.** Saying yes grants a normal, capped 5-minute session for that one app
  (same cap as any other entertainment session — this isn't a loophole to a
  longer grant). The moment it expires, Guardian leaves that app
  (`GLOBAL_ACTION_HOME`) and opens the AI Tutor already greeting you with
  what's next ("Time's up on that — let's get back to…"), based on the same
  calendar/target logic as the nudge. **Honest limit**: that automatic
  close-and-redirect depends on Guardian's accessibility service still being
  alive at that exact moment; if Android has killed it, the redirect quietly
  doesn't fire, but a tappable notification saying "Time's up — back to: …"
  always appears either way, so you're never left with just a silently
  expired timer.
- **"Open \<app name\>" — with your permission, every time.** Typing or saying
  "open Calendar" / "launch YouTube" (or any other installed app) in the AI
  Tutor chat has Guardian look for a matching installed app by name and ask
  **"Open X? (yes/no)"** before doing anything. Nothing launches without that
  explicit confirmation — this was built specifically so "it should be able
  to open any other apps with my permission" means permission every time, not
  a one-time grant. **Honest limit**: the name match is best-effort fuzzy
  matching (exact label, then substring either direction) over apps with a
  home-screen icon — a slightly-off name might match the wrong app or none at
  all, which is exactly why the confirmation step exists.

None of Phase 4 touches the one hard line above: `NEVER_CLASSIFY_PACKAGES`
still applies, unchanged, and the generic "open an app" command can open
WhatsApp or Chrome the same way it opens any other app (that's just launching
it, the same as tapping its icon) — it still never reads what's inside them.

## Phase 5: calls, messages, a browser that stays out of your tabs, and "good morning"

Everything here follows the same rule as Phase 4's "open an app": Guardian
proposes the exact action in plain words and waits for an explicit yes/no
before anything happens — never "with my permission" once, up front, as a
blanket toggle.

- **"Call Mom" / "call 9876543210"** — say or type it, and Guardian looks the
  name up in your contacts (if you've granted Contacts access — otherwise it
  just asks you for the number directly rather than failing silently), then
  asks **"Call X (number)? (yes/no)"**. Only on "yes" does it request the
  Phone permission (if not already granted) and place the call via Android's
  own dialer — there's no path that dials without that confirmation.
- **"Text Mom: running late"** — same lookup-then-confirm flow, then sends a
  real SMS via Android's own `SmsManager` once you say yes. No UI automation
  involved, so this one is fully reliable (unlike the ChatGPT handoff).
- **"Whatsapp Priya: let's meet at 5"** — looks the contact up, confirms, then
  opens WhatsApp with that chat and your message already typed into the
  compose box (via WhatsApp's own `wa.me` link — the same mechanism a
  "click to WhatsApp" button on a website uses). **Guardian stops there and
  never taps WhatsApp's own Send button itself** — the last tap is always
  yours. This isn't a reliability shortcut, it's the same boundary as
  `NEVER_CLASSIFY_PACKAGES` above: WhatsApp is a messaging app Guardian
  doesn't drive the UI of, full stop, even for an action you asked for.
- **"Search for X" / "look up X"** — confirms, then opens a Google search for
  X in a **brand-new Chrome tab** via a plain link-open (`ACTION_VIEW`), the
  same thing tapping a link from any other app does. Guardian has no API to
  list, read, or switch to tabs you already had open, and doesn't try — it
  only ever creates a new one.
- **"Good morning"** — say or type it any time and Guardian greets you and
  reads back today's plan (your next Calendar events still ahead today, plus
  your study target, in plain language). You can also set a **"Good morning"
  briefing time** in Alarms, separate from the wake-up time above: at that
  time, Guardian's own alarm fires automatically and speaks + notifies the
  same greeting, without you having to say anything first.

**Two honest limits worth knowing:**
- There's no passive, always-listening "say the phrase anytime and it hears
  you" wake-word, the way "Hey Siri" works. Building that would mean a
  persistent background microphone listener — a meaningfully bigger privacy
  and battery commitment than anything else in this app — so instead there
  are two concrete triggers: say "good morning" while you have Guardian open
  (mic button or typing), or set the Alarms-tab briefing time for an
  automatic daily one.
- Guardian's wake-up "alarm" (in Alarms, Phase 1/2) only opens your phone's
  stock Clock app with the time pre-filled — Android has no public API that
  tells a third-party app when a Clock-app alarm actually rings, so Guardian
  cannot hook "good morning" to that alarm firing. The morning-briefing time
  is a second, separate, Guardian-owned alarm for exactly this reason.

## What it does

1. **Monitors your chosen apps** using an Accessibility Service (to detect the
   moment a monitored app comes to the foreground) plus the standard Android
   Usage Access API (for daily time totals).
2. **Requires a check-in before granting access** to a monitored app: a short
   screen asks why you want in, optionally gets a one-line nudge from an AI
   model, and only then starts a session — always at your own tap, never
   automatically.
3. **Caps sessions at 5 minutes by default** (configurable 1–5 minutes in
   Settings; the hard ceiling lives in `Constants.MAX_SESSION_MINUTES` in
   plain, readable Kotlin — change it yourself if you want a different limit).
4. **Survives restarts.** Sessions are stored as absolute start/end timestamps
   in a local Room database, not a countdown held in memory — so killing the
   app, rebooting the phone, or Android killing the background process never
   resets or extends a session.
5. **Splits useful vs. wasted time** for apps you opt into "content
   classification" (YouTube by default — toggle per app in the app picker).
   See **How content classification works** below for exactly what this reads
   and why it's a deliberate trade-off, not full screen recording.
6. **A floating companion ("minibot")** sits on your home screen like a chat
   head — tap it to open the dashboard. A single **Freeze** button (on the
   dashboard) pauses Guardian entirely: no gating, no classification, no
   gating screen, until you tap **Resume**. The bot's icon itself just shows
   active/frozen status; it never reads or reacts to anything on screen.
7. **A futuristic dashboard** with a glowing ring gauge showing today's useful
   vs. wasted minutes, your study/work target, and one-tap access to the AI
   tutor, Alarms, app picker, and reports.
8. **An in-app AI tutor** (your own OpenAI key) that answers study questions
   at any level, and — when Google Drive is connected — can assess your
   performance against your real weekly usage report. Its conversation memory
   is stored in your Google Drive (with a local cache so it still works
   offline), not just on the phone.
9. **Google Drive reports**, weekly and monthly, uploaded automatically to a
   `Personal Accountability Guardian` folder in your own Drive — see
   **Google Drive setup** below. Once a report is confirmed uploaded, the
   matching local raw logs are deleted, so the phone only ever holds the
   current week's data plus whatever's still mid-sync.
10. **Alarms**: a wake-up time that opens your phone's own Clock app
    pre-filled (so the real alarm — sound, snooze, lock screen — is handled by
    Android, not reinvented here), plus local, no-network study
    start/end reminders that re-arm daily and after a reboot.
11. **Emergency override**, always visible on the check-in screen, that lets
    you in immediately — logged in the daily report as an override, never
    hidden.
12. **Never touches essential functions.** The phone/dialer, SMS, Settings,
    system UI, and Guardian itself are hard-excluded from monitoring
    (`Constants.ALWAYS_ALLOWED_PACKAGES`), whatever you select in the app
    picker.
13. **No analytics, no generic cloud backup.** `allowBackup="false"` and
    explicit data-extraction-rules mean nothing about your usage leaves the
    device except: (a) the minimal text sent to OpenAI when the AI toggle is
    on, and (b) the reports/memory file you explicitly connect to your own
    Google Drive.

## How content classification works (important trade-off)

You asked for Guardian to "view full screen" and separate useful from wasted
time. **Guardian deliberately does not do this with screen recording or image
analysis** — that would mean capturing everything on your screen (passwords,
messages, anything), and it's heavy enough to fight the "low memory" goal on a
2GB-RAM phone. Instead, for apps you opt in per-app ("Split useful vs. wasted
time" toggle in the app picker, under their monitoring switch):

- Guardian reads short on-screen **text** via the Accessibility API — in
  practice, the most prominent text node on screen, which for YouTube is
  almost always the video title. It does **not** take screenshots, record
  video, or dump the full screen's content.
- This only happens **while a session is already active** for that app, and
  samples are heavily throttled (at most every few seconds).
- The title is classified as useful/wasted by a local keyword list first
  (instant, fully offline); only if that's inconclusive, and only if you've
  turned on the AI toggle with a key configured, is the title sent to OpenAI
  for a one-word classification.
- Because this reads real on-screen text (not just the app's identity), it's
  a genuine step up in what Guardian can see, compared to the base
  monitoring. It's disabled by default per app, off entirely unless you turn
  it on, and limited to apps you explicitly opt in.
- Accuracy is best-effort: it depends on which text node happens to be
  longest on screen, which varies by app version/layout. Treat the
  useful/wasted split as a helpful estimate, not an exact log.

## What it honestly can't do

Guardian is built to be transparent, not unbeatable. It does **not** claim
monitoring or blocking is unbypassable, because it isn't:

- You can uninstall the app, disable its Accessibility Service, or revoke
  Usage Access / overlay / battery-optimization permissions at any time, in
  system Settings.
- The floating bot and dashboard both expose this plainly — Settings links
  straight to Android's own app permissions screen.

Two other things worth being upfront about, since they came up directly:

- **The ChatGPT handoff (Phase 3) is explicitly best-effort, not reliable
  automation.** One app driving another app's UI by simulating taps/typing is
  fragile and breaks on any UI update — this project builds it because it was
  asked for even after that caveat, with a clipboard-copy fallback for when it
  fails (see **About the ChatGPT handoff** above). The AI Tutor screen inside
  Guardian does the same underlying job (answers, explains, remembers
  context) using your own OpenAI key directly, with no such fragility — use
  that when you want something that reliably works.
- **Reports can't be "nowhere on the phone, ever."** Guardian needs some
  local state to keep working offline and survive reboots (that's also what
  requirement "survives restarts" depends on). What it does do: keep only
  the current week's raw logs locally, and delete older ones automatically
  once they're confirmed safely uploaded to your Drive.
- **"Good morning" has no passive wake-word** — see Phase 5 above. It fires
  only when you say/type it yourself, or at a fixed daily time you set.
- **The WhatsApp message command never auto-sends.** It prefills your message
  and opens the chat; you tap Send. This is deliberate, not a missing feature
  — see Phase 5's reasoning above.
- **"Call X" / "text X" by name depends on Contacts permission and a
  reasonable name match.** Decline that permission, or type a name that
  doesn't match any contact, and Guardian asks for the raw number instead of
  guessing.

## Project structure

```
app/src/main/java/com/personalguardian/accountability/
  data/            Room entities, DAOs, database
  repository/      GuardianRepository — single source of truth for session/usage/report logic
  content/         ContentCategory, ContentClassifier (title-based useful/waste classification)
  service/         GuardianAccessibilityService, GuardianForegroundService, FloatingBotController,
                   BootReceiver, DailyResetReceiver, StudyReminderReceiver
  ui/              SplashActivity, OnboardingActivity, MainActivity (dashboard), AppSelectionActivity,
                   PermissionGateActivity, StudyTargetActivity, SettingsActivity, ReportsActivity,
                   AiTutorActivity, AlarmsActivity, GaugeRingView, ScrollNudgeActivity,
                   QuickMenuActivity, ScreenCaptureActivity
  ai/              AiAccountabilityClient, AiChatClient (text + vision), AiMemoryStore (OpenAI via
                   HttpURLConnection + org.json — no extra networking library needed)
  voice/           VoiceController (on-device SpeechRecognizer + TextToSpeech)
  youtube/         YouTubeSearchClient, LanguageHeuristic, VideoRanker, LectureLauncher
  vision/          ExplainThisClient (single-frame → AI explanation)
  automation/      ChatGptAutomator (best-effort Accessibility-based UI fill for the ChatGPT app)
  calendar/        CalendarClient (plain Calendar v3 REST calls, calendar.events scope only)
  drive/           DriveAuthManager (Google Sign-In), DriveClient (plain Drive v3 REST calls)
  work/            DriveSyncWorker, DriveSyncScheduler (WorkManager, weekly)
  security/        SecureKeyStore (EncryptedSharedPreferences wrapper)
  util/            Constants (incl. NEVER_CLASSIFY_PACKAGES), TimeUtils, PermissionUtils
```

No Jetpack Compose, no heavyweight networking or Google API client libraries —
plain XML layouts with ViewBinding and Material Components, Google Sign-In
without the full Drive SDK, plain `HttpURLConnection` REST calls — chosen to
keep the app light on a 2GB-RAM device even with cloud sync and AI added.

## Permissions explained (also shown in-app during setup)

| Permission | Why Guardian asks for it |
|---|---|
| Usage Access | To measure daily time-per-app for your report |
| Accessibility Service | The **only required** permission — detects when a monitored app opens, and (opt-in per app) reads a title for useful/waste classification |
| Display over other apps | Lets the floating companion and check-in screen appear |
| Notifications | Shows the persistent status notification and study reminders |
| Ignore battery optimizations | Stops Android from killing Guardian and losing session accuracy |
| Internet | Only used for: optional AI check-ins/tutor calls, optional Google Drive/Calendar sync, and YouTube/ChatGPT lookups you ask for |
| Set alarm | Lets the Alarms screen hand a wake-up time to your phone's own Clock app |
| Record audio | Only while you're holding the 🎤 button in the AI Tutor screen — on-device speech recognition, not sent anywhere beyond the device's own recognizer |
| Screen capture (one-shot) | Only when you tap "Explain what's on screen" — Android's own system dialog, asked fresh every single time, for a single frame |
| Phone (call) | Only requested the moment you confirm a "Call X?" prompt — never asked for up front, and never used to dial without that confirmation |
| SMS | Only requested the moment you confirm a "Text X?" prompt — same as Phone above |
| Contacts (optional) | Lets "call Mom" / "text Priya" resolve a name to a number. If you decline, Guardian asks you for the raw phone number instead of failing silently |

Every permission is requested through Onboarding with an explanation on
screen first, and every one except the Accessibility Service is skippable —
Guardian degrades gracefully rather than refusing to run.

## Google Drive setup (one-time, ~10 minutes, free)

Reports and AI-tutor memory upload to **your own** Google Drive, in a folder
named "Personal Accountability Guardian" that only this app touches
(`drive.file` scope — Guardian cannot see anything else in your Drive). Google
requires any app's own developer to register it before Sign-In will work, so
you'll do this once for your own build:

1. Go to https://console.cloud.google.com/ and create a new project (or reuse
   one you already have).
2. **APIs & Services → Library**: search for "Google Drive API" and enable it.
3. **APIs & Services → OAuth consent screen**: choose **External**, fill in
   an app name (e.g. "Guardian") and your own email for the required fields,
   and add your own Google account under **Test users** (while the app is
   unverified/"Testing", only test users you list can sign in — that's fine
   for personal use).
4. **APIs & Services → Credentials → Create Credentials → OAuth client ID**:
   - Application type: **Android**
   - Package name: `com.personalguardian.accountability` for a release build,
     or `com.personalguardian.accountability.debug` for a debug build (the
     workflow's default) — you'll likely want to register **both**.
   - SHA-1 certificate fingerprint: get this from the keystore that signs
     your build. For the debug key GitHub Actions/Android Studio uses by
     default:
     ```bash
     keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android
     ```
     For your own release keystore (see "Signing a release build" below),
     swap in that file and alias instead.
   - Save. (This Android-type client has no secret to protect — Google ties
     it to your package name + SHA-1 instead, so there's nothing sensitive
     to put in the app's source either way.)
5. That's it — no code change needed. In Guardian, go to **Settings → Connect
   Google Drive** and sign in with the same Google account you added as a
   test user.

If sign-in fails with an error about the app not being verified or the
SHA-1/package not matching, double check step 4 matches exactly the keystore
that actually signed the APK you installed.

If you also want Calendar access, turn on **Settings → "Let the AI tutor see
today's Google Calendar"** *before* connecting Drive (or disconnect and
reconnect after turning it on) — Google Sign-In asks for all requested scopes
in one consent flow, so the extra Calendar permission only shows up if it was
already requested when you sign in. No separate Cloud Console step is needed
for Calendar — it rides on the same OAuth client as Drive, and the
`calendar.events` scope only lets Guardian read/create events, never change
calendar settings or sharing.

## YouTube API key setup (one-time, ~3 minutes, free)

Needed for "find me a lecture." Uses the YouTube Data API v3, which is
separate from Drive/Calendar and doesn't need Sign-In — just an API key:

1. In the same (or any) Google Cloud project, go to **APIs & Services →
   Library**, search for "YouTube Data API v3", and enable it.
2. **APIs & Services → Credentials → Create Credentials → API key.** Copy
   the key it gives you.
3. (Recommended, not required) Click the new key to restrict it: under "API
   restrictions," limit it to "YouTube Data API v3" so it can't be used for
   anything else if it ever leaked.
4. In Guardian, go to **Settings → YouTube API key** and paste it in. Like
   the OpenAI key, it's stored only in encrypted local storage on your
   device — never hardcoded or committed.

The free tier (10,000 "quota units" a day) comfortably covers personal use —
each "find me a lecture" search costs about 100 units.

## Building it yourself

### Requirements
- JDK 17
- Android SDK (platform 34, build-tools 34.0.0) — or just let Android Studio
  install them, or let GitHub Actions do it (see below)

### Locally (with Android Studio)
1. Open the project folder in Android Studio (Koala/Ladybug or newer).
2. Let it sync Gradle and download the SDK components it prompts for.
3. Run on a device/emulator, or Build → Generate Signed Bundle/APK.

### Locally (command line, no Android Studio)
```bash
# from the project root, with ANDROID_HOME pointing at an installed SDK
gradle wrapper --gradle-version 8.9   # one-time, generates gradlew
./gradlew assembleDebug
# APK lands in app/build/outputs/apk/debug/
```

### Via GitHub Actions (recommended if you don't have Android Studio set up)
1. Push this project to a GitHub repository.
2. The included workflow, `.github/workflows/android-build.yml`, runs
   automatically on every push to `main` (and can be triggered manually from
   the Actions tab). It installs the Android SDK and Gradle itself — no setup
   needed on your end.
3. Download the built APK from the workflow run's **Artifacts** section
   (`guardian-debug-apk`).
4. Copy it to your phone and install it (you'll need to allow "install from
   unknown sources" for whichever app you use to open the file, since this
   isn't distributed through the Play Store).

#### Signing a release build (optional)
By default, `assembleRelease` falls back to the debug signing key so the
workflow still produces something installable. To sign with your own release
key instead, generate a keystore once:
```bash
keytool -genkeypair -v -keystore release.keystore -alias guardian \
  -keyalg RSA -keysize 2048 -validity 10000
```
then add these as **repository secrets** (Settings → Secrets and variables →
Actions) — never commit the keystore itself:
- `RELEASE_KEYSTORE_BASE64` (output of `base64 -i release.keystore`)
- `RELEASE_KEYSTORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

Remember to also register this keystore's SHA-1 as a second Android OAuth
client (see Google Drive setup, step 4) if you want Drive sign-in to work on
a release build too.

## Installing on your phone

1. Grab `app-debug.apk` (or your signed release APK) from the Actions
   artifact or your local build.
2. Transfer it to your phone (USB, email to yourself, cloud storage — your
   choice).
3. Open the file on your phone and allow installation from that source when
   prompted (Android 10: Settings → Apps → Special access → Install unknown
   apps).
4. Open Guardian and follow the on-screen setup — it explains and requests
   each permission one at a time.
5. Go to **Choose apps to monitor** and turn on Instagram, YouTube, or
   whatever else you want a speed bump in front of. Optionally flip on
   "Split useful vs. wasted time" for apps like YouTube.
6. Optionally set a daily study/work target, connect Google Drive, turn on
   the AI tutor/check-ins with your own OpenAI key, and set your wake-up and
   study-reminder times in Alarms.
7. Optionally add a YouTube API key in Settings for "find me a lecture," and
   long-press the floating companion any time for the quick menu ("Ask
   Guardian" by voice/text, or "Explain what's on screen").

## Using your own OpenAI key (optional)

1. Create a key at https://platform.openai.com/api-keys.
2. In Guardian, go to **Settings**, toggle **Enable AI accountability
   check-ins**, paste the key, and tap **Save key**. The same key powers the
   AI Tutor screen and (as a second-pass check) content classification.
3. It's stored only in encrypted local storage on your device
   (`EncryptedSharedPreferences`, AES-256-GCM, key in the Android Keystore) —
   never hardcoded, committed, or built into the APK. Clear the key field and
   save again (or toggle AI off) to remove it at any time.
4. With AI off, or when there's no network, everything still works —
   check-ins use a local rule, and classification uses the local keyword
   list only.

## Privacy summary

- All session history, app choices, and usage logs stay in a local SQLite
  (Room) database on your device — `allowBackup="false"`, no cloud backup, no
  device-transfer inclusion, no analytics or telemetry of any kind.
- The only network calls Guardian ever makes are to `api.openai.com` (AI
  check-ins, tutor chat, classification fallback, and "explain this" images —
  only when the AI toggle is on or you trigger those features), to Google's
  Sign-In/Drive/Calendar endpoints (only once you connect your account, and
  only for the scopes you've turned on), and to YouTube's Data API (only when
  you ask for a lecture, using your own key). Voice input/output never
  leaves the device — it's Android's own on-device speech APIs, not a cloud
  call.
- Content classification reads short on-screen text — never a screenshot,
  never a full window dump — and only for apps you individually opt into it;
  messaging apps and browsers can never have this turned on, by design (see
  `Constants.NEVER_CLASSIFY_PACKAGES`), not just by default.
- The ChatGPT-handoff automation only ever acts within the ChatGPT app itself,
  and only to type in and send the one question you asked — it never reads
  anything already in that app's conversation.
- "Explain what's on screen" takes exactly one frame per tap, processed and
  then discarded — Guardian doesn't save or upload screenshots.
- Reports and AI-tutor memory in Drive contain dates, app package names, and
  usage minutes/titles-you-asked-about — no device identifiers, no contacts,
  no messages, nothing beyond what Guardian itself tracks.
