# Forever Jukebox Android

[![Release](https://img.shields.io/github/v/release/creightonlinza/forever-jukebox-android?label=release)](https://github.com/creightonlinza/forever-jukebox-android/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/creightonlinza/forever-jukebox-android/total?label=downloads)](https://github.com/creightonlinza/forever-jukebox-android/releases/latest)
[![Android CI](https://github.com/creightonlinza/forever-jukebox-android/actions/workflows/android-ci.yml/badge.svg?branch=main)](https://github.com/creightonlinza/forever-jukebox-android/actions/workflows/android-ci.yml)
[![VirusTotal](https://img.shields.io/badge/VirusTotal-scan%20report-394EFF?logo=virustotal&logoColor=white)](https://github.com/creightonlinza/forever-jukebox-android/releases/latest)
[![Build attestation](https://img.shields.io/badge/build-attested-2ea44f?logo=github)](https://github.com/creightonlinza/forever-jukebox-android/attestations)

Native Android port (Jetpack Compose) for 1:1 feature parity against the Forever Jukebox web UI.

## Download

### Full release (GitHub)

[![Download APK](https://img.shields.io/github/v/release/creightonlinza/forever-jukebox-android?style=for-the-badge&logo=android&logoColor=white&label=Download%20APK&color=3ddc84)](https://github.com/creightonlinza/forever-jukebox-android/releases/latest)

Local mode (fully on-device analysis and playback) plus Server mode (Top Songs,
Search, favorites sync) for use with a self-hosted
[backend](https://github.com/creightonlinza/forever-jukebox).

### FJ Local (Google Play)

<a href="https://play.google.com/store/apps/details?id=com.foreverjukebox.app.play"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80"></a>

The official Play Store app. Local mode only, no backend needed.

The two builds use different application IDs, so both can be installed side by side.

### Verify the full release APK

These checks apply to GitHub releases. The Play Store app is signed via Play App Signing.

- **Virus scan:** the release notes link to the VirusTotal report for the APK.
- **Signing certificate (SHA-256):**

  ```text
  B5:30:EB:FD:C1:7E:C2:D0:1A:2E:9A:9D:D9:DD:02:CA:5D:2F:E0:7A:E2:C6:E5:F8:45:E7:FF:41:FD:78:B4:4D
  ```

## Features

- Native engine + visualization (ported from the TypeScript web engine).
- Local mode: on-device analysis from audio files, with local caching for faster reloads.
- Server mode: Music discovery plus Top/Trending/Recent/Favorites flows from API.
- Visualization layouts, fullscreen, and tuning controls.
- Autocanonizer playback mode.
- Chromecast support (both modes) via the relay receiver (see [Build Properties](#build-properties)).
- Theme toggle (system/light/dark).
- Low-latency native PCM playback (Oboe) for beat-accurate jumping.

## Modes

### Local mode

- No backend is required.
- Use the **Input** tab to pick an audio file from the device.
- Analysis runs fully on-device, then playback uses the native engine/visualization.
- Results are cached in app cache storage and can be cleared from Settings.
- Very long tracks that exceed the app's memory budget are rejected with a
  clear error before analysis starts (the limit scales with the device's
  per-app heap).

### Server mode

- Requires a running [backend API + worker](https://github.com/creightonlinza/forever-jukebox).
- Requires a valid base URL (`http://` or `https://` with a host).
- Server mode unlocks the **Top Songs** and **Search** tabs, plus server-backed favorites sync.
- You can switch modes later from Settings.

## Running Locally

1. Open this repository root in Android Studio.
2. Build and install a debug APK of the `full` flavor (the `play` flavor is the
   local-only Play Store build):

   ```bash
   ./gradlew installFullDebug
   ```

3. On first launch, choose Local or Server mode.
4. If you choose Server mode, ensure your API/worker are running and set the API base URL (for example `http://10.0.2.2:8000` on the emulator).

## Build Properties

Cast and Play-build feedback are off unless these Gradle properties are set
(`~/.gradle/gradle.properties`, `-P<name>=<value>` or `ORG_GRADLE_PROJECT_<name>`):

- `relayCastBaseUrl`: base URL of your Cast relay.
- `relayCastAppIdFull`, `relayCastAppIdPlay`: Cast receiver app ID for each flavor.
- `feedbackForm`: Play flavor only, in the format of the server's `feedback_form` app-config value.
- `debugFirebaseCollection`: `true` makes a debug build send Crashlytics and Analytics data. Debug builds send none by default.

## Local Mode Native Dependencies

Local mode feature extraction requires native analysis libraries:

- `madmom_beats_port_ffi` is fetched automatically during Gradle `preBuild`.
- Essentia must be available for `local_analysis_jni`.

If you see an error about Essentia not being linked into `local_analysis_jni`,
fetch prebuilt Android artifacts:

```bash
./third_party/essentia/fetch_prebuilt_from_rn_essentia_static.sh
```

This populates:

- `third_party/essentia/prebuilt/active/<abi>/libessentia.a`
- `third_party/essentia/prebuilt/active/include/essentia/...`

Optional advanced path: build Essentia from upstream source using
`./third_party/essentia/build_android_from_upstream.sh` (requires
`pkg-config` + `eigen3` development headers).

## License

Forever Jukebox Android is free, open-source software licensed under the
**GNU Affero General Public License v3.0** — see [`LICENSE`](LICENSE).

The whole app is AGPLv3 because it statically links
[Essentia](https://essentia.upf.edu/) (AGPLv3) for on-device audio analysis,
which makes the combined work a derivative covered by AGPLv3. The complete
corresponding source is this repository:
<https://github.com/creightonlinza/forever-jukebox-android>.

Copyright © Creighton Linza and contributors.

Third-party components and their licenses (Essentia, madmom-beats-port/madmom
models, SpeexDSP, Oboe, and others) are documented in
[`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md). The
madmom-beats-port runtime code is BSD 2-Clause; the app is non-commercial
(no ads, no purchases), which matters because the bundled madmom beat-detection
models are licensed CC BY-NC-SA 4.0 (non-commercial) — see that file for
details.
