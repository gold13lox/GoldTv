<p align="center"><img src="docs/banner.png" alt="GoldTv" width="640"></p>

# GoldTv

A free, open-source IPTV player for Android TV and Fire TV, built to **not lag**: smart buffering, instant reconnects, and VPN-aware networking (works well with NordVPN). No ads, no account, no tracking.
**GoldTv contains no channels or content.** You bring your own Xtream Codes login or M3U playlist.

## Install on a Fire TV Stick (no computer needed)

1. On the Fire TV: Settings → My Fire TV → Developer Options → allow **Apps from Unknown Sources** (or, on newer Fire OS, **Install unknown apps** → Downloader → On). If Developer Options is hidden: Settings → My Fire TV → About → click the device name 7 times.
2. Install the free **Downloader** app from the Amazon Appstore.
3. Open Downloader and enter:
   `https://github.com/gold13lox/GoldTv/releases/download/latest/GoldTv.apk`
4. Press **Install**. To update later, repeat step 3: the new version installs over the old one and keeps your settings.

Every change pushed to this repo is built automatically by GitHub Actions; the newest APK is always on the [latest release](https://github.com/gold13lox/GoldTv/releases/tag/latest).

Version 0.1 · Kotlin · Jetpack Compose · Media3/ExoPlayer

---

## What it does

**Library & discovery**
- Xtream Codes or M3U (a pasted `get.php?username=…` link is recognised as Xtream automatically)
- Duplicates merged: "The Matrix 4K", "The Matrix FHD" and "|EN| The Matrix (1999)" become one title with three sources
- Automatic genres: hundreds of provider categories collapse into Action, Comedy, Anime, Horror… Genre names in several languages (EN, DE, FR, ES, IT, PT, TR, PL) are understood, and with TMDB anime is detected even when the provider files it under random categories
- Netflix-style home: backdrop, logo, ratings and plot follow whatever you focus
- Rows: Continue watching, Top 10 today, Because you watched…, My list, Recently added, Top rated, one row per genre
- Ratings from IMDb, Rotten Tomatoes and TMDB, for movies, series and single episodes
- Sort by real IMDb rating instead of the provider's number
- Typo-tolerant search ("brekin bad", "one pice", "lotr") across movies, series, channels and actors
- Actor & director pages showing which of their titles are in **your** playlist
- Series pages with seasons, episode thumbnails, descriptions, per-episode ratings, watched marks, and **Jump to episode** for 1000-episode shows

**Playback**
- Picks the best source automatically (4K → FHD → HD, capped by a setting) and switches to the next one if a stream fails or stutters
- Skip intro / auto next episode with countdown. Mark the intro and credits once per show from the ☰ menu; every episode then uses them
- Remembers your audio and subtitle language per show
- DTS / Dolby Digital / TrueHD decoded on-device (works over Bluetooth headphones), or passed through to an HDMI receiver
- Resume where you left off

**Live TV**
- Channels grouped into News, Sports, Movies, Kids… (provider categories optional)
- Now/next with progress, channel up/down zapping, favorites
- **TV Guide** grid (XMLTV / provider EPG): watch now, catch-up on past shows, schedule recordings for future ones
- **Start over** on channels with catch-up
- **Recording**: record now (30/60/120 min) or a whole show; plays back in the app
- **Multi-view**: up to 4 channels at once; the focused one has sound

**Household**
- "Who's watching?" profiles, each with its own history, My list, favorites and track memory
- Parental controls per profile: kids mode, PIN, hide adult categories, block genres

**Customise**
- Accent colour, card size, text size, font, ratings on posters

**Easy setup**
- Type your login on your phone: the setup screen shows an address like `http://192.168.1.40:8686` to open on any phone on the same Wi-Fi

---

## Build it yourself (Windows 11)

You need **Android Studio** (free): https://developer.android.com/studio . Run the installer and keep the default options.

1. Open Android Studio → **Open** → choose this project folder. If it asks, click **Trust Project**.
2. Wait for "Gradle sync" at the bottom to finish. The first time downloads a lot (10–15 min). If Windows Firewall asks about Java or Android Studio, click **Allow**. If Studio offers to install missing SDK pieces or upgrade the Android Gradle Plugin, accept.
3. **Test on an emulator first:** Device Manager (phone icon, right edge) → **+** → **Create Virtual Device** → *TV* → *Television (1080p)* → pick the recommended system image → Finish. Select it in the device dropdown at the top and press the green **▶ Run**.
4. **Install on a Fire TV Stick:**
   - On the Fire TV: Settings → My Fire TV → About → click the device name 7 times to unlock Developer Options. Then Developer Options → **ADB debugging: ON**.
   - Find its IP: Settings → My Fire TV → About → Network.
   - In Android Studio open the **Terminal** tab at the bottom and type (with your Fire TV's IP):

     `& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" connect 192.168.x.x:5555`

   - On the TV, tick **Always allow** and press OK. The Fire TV now appears in the device dropdown → **▶ Run**.
   - The PC and the Fire TV must be on the same Wi-Fi.
5. **Make a shareable APK:** Build → Generate App Bundles or APKs → Generate APKs. The file lands in `app\build\outputs\apk\debug\`.

On a Mac the steps are the same; the adb command is `~/Library/Android/sdk/platform-tools/adb connect 192.168.x.x:5555`.

### Optional free API keys
- **TMDB** (artwork, cast, genres, trending, episode info): themoviedb.org → Settings → API
- **OMDb** (IMDb + Rotten Tomatoes ratings): omdbapi.com/apikey.aspx

Add them during setup or later under Settings → Ratings & artwork. Without them the app uses your provider's own info.

---

## Remote controls

| Where | Button | Does |
|---|---|---|
| Anywhere | Hold OK | Add/remove from My list (posters), channel actions (Live TV) |
| Player | ☰ Menu or ▲ | Options: audio, subtitles, source, skip marks, start over, multi-view |
| Player (live) | ▲ / ▼ or CH+/CH− | Zap channels |
| Player | OK while "Skip intro" shows | Skip it |
| Next-episode card | OK / Back | Play now / keep watching |

---

## Status: please read

The app compiles and is built automatically on GitHub, but it is early (0.1) and hasn't had much real-world testing yet. Please open an issue if something breaks.

Known limits in 0.1:
- **Skip intro is learned, not detected.** Mark the intro once per show (☰ → Skip intro & credits). Automatic detection (audio fingerprinting) is on the roadmap.
- **Pausing live TV** works on HLS streams and on channels with catch-up (Start over). A local rewind buffer for plain `.ts` streams isn't built yet.
- **Scheduled recordings** on Android 12+ (Google TV) may be blocked by Android if GoldTv is fully closed. Fire TV (Fire OS 7/8) is fine.
- **Multi-view**: cheaper sticks can usually decode only 2 HD streams at once.
- English UI only so far.
- Returning from a details page puts focus back on the left menu rather than the poster you came from.

---

## Adding features later

The code is split so new things slot in without touching everything:

| Want to add… | Where |
|---|---|
| A home-screen row | `Library.kt` (logic) + `buildHomeRows()` in `ui/screens/MainScreen.kt` |
| A setting | `AppSettings` in `data/Models.kt` + a `Choices(...)` line in `ui/screens/SettingsScreen.kt` |
| A new screen | add to `Screen` in `ui/AppViewModel.kt` + one line in `ui/ReelboxApp.kt` |
| A left-menu tab | `Tab` enum in `ui/AppViewModel.kt` + `MainScreen` `when` |
| A player option | `OptionsPanel` in `player/PlayerScreen.kt` |
| A metadata source | `MetadataRepo.kt` |
| A genre keyword or language | `GenreClassifier.kt` |
| A new playlist type | `CatalogRepository.kt` (produce `Raw` items; merging/genres come for free) |

### Roadmap ideas
- Automatic intro/credits detection
- Local timeshift buffer for `.ts` live streams
- More UI languages
- Trakt sync, watchlist import
- Reminders for upcoming shows
- Backup/restore settings via phone
- Return focus to the last-focused poster

---

## Project layout

```
app/src/main/java/app/reelbox/tv/
  App.kt, MainActivity.kt        app start, remote-key hook
  data/                          playlists, metadata, EPG, recordings, storage (no UI)
  ui/                            theme, navigation, view model
  ui/screens/                    setup, profiles, home/browse/search, details, live/guide, settings
  ui/components/                 focusable cards, buttons, rows
  player/                        player, options panel, multi-view
```

Everything you set (playlists, profiles, history, settings) lives in one file on the device: `state.json` in the app's private storage.
