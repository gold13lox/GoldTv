# GoldTv – notes for AI agents and contributors

GoldTv is an IPTV **player** for Android TV / Fire TV. It contains no channels or content: users bring their own Xtream Codes login or M3U playlist. Never add built-in stream sources, provider lists or links to content.

- Kotlin + Jetpack Compose, Media3/ExoPlayer 1.5.x, minSdk 22 (old Fire OS), compileSdk 35. Package: `app.reelbox.tv` (code), applicationId `app.goldtv.tv`.
- Built by GitHub Actions (`.github/workflows/build.yml`) on every push; `main` publishes the `latest` release APK. If you can't compile locally, push a branch and read the build log.
- Target hardware is a Fire TV Stick: little RAM, weak CPU, D-pad remote. Keep work off the main thread, keep lists lazy with stable keys, and make every screen fully usable with a remote (initial focus, no focus traps).
- Smooth playback is the top priority (the project exists because other players lag). Network/VPN changes come from `net/NetworkMonitor.kt`; require-VPN logic lives in `net/VpnGate.kt`.
- Work in small branches per feature so several agents can work in parallel; avoid reformatting files you don't own.
