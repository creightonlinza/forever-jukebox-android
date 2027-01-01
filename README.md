# Forever Jukebox Android

[![Release](https://img.shields.io/github/v/release/creightonlinza/forever-jukebox-android?label=release)](https://github.com/creightonlinza/forever-jukebox-android/releases/latest)
[![Play downloads](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fplaybadges.pavi2410.com%2Fapp%2Fdetails%3Fid%3Dcom.foreverjukebox.app.play&query=%24.maxInstalls&label=Play%20downloads&logo=googleplay&logoColor=white&color=2ea44f)](https://play.google.com/store/apps/details?id=com.foreverjukebox.app.play)
[![Android CI](https://github.com/creightonlinza/forever-jukebox-android/actions/workflows/android-ci.yml/badge.svg?branch=main)](https://github.com/creightonlinza/forever-jukebox-android/actions/workflows/android-ci.yml)
[![VirusTotal](https://img.shields.io/badge/VirusTotal-scanned%20every%20release-2ea44f?logo=virustotal&logoColor=white)](https://github.com/creightonlinza/forever-jukebox-android/releases/latest)
[![Build attestation](https://img.shields.io/badge/build-attested-2ea44f?logo=github)](https://github.com/creightonlinza/forever-jukebox-android/attestations)

Forever Jukebox plays a song forever. It finds beats that sound alike and jumps between them.
Audio analysis can run fully on your device. The app has no accounts, no ads and no purchases.

This is the native Android version of the [Forever Jukebox](https://github.com/creightonlinza/forever-jukebox) web app.

![Forever Jukebox on a tablet: the top songs list beside a ring of beats, with lines between beats that sound alike](docs/images/forever-jukebox.png)

## Download

Requires Android 8.0 or later.

### Full release (GitHub)

[![Download APK](https://img.shields.io/github/v/release/creightonlinza/forever-jukebox-android?style=for-the-badge&logo=android&logoColor=white&label=Download%20APK&color=3ddc84)](https://github.com/creightonlinza/forever-jukebox-android/releases/latest)

Local mode (fully on-device analysis and playback) plus Server mode (top songs,
search, favorites sync) for use with a self-hosted
[backend](https://github.com/creightonlinza/forever-jukebox).

### FJ Local (Google Play)

<a href="https://play.google.com/store/apps/details?id=com.foreverjukebox.app.play"><img src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" alt="Get it on Google Play" height="80"></a>

The official Play Store app. Local mode only, no backend needed.

The two builds use different application IDs, so both can be installed side by side.

## Features

- Three playback modes: Jukebox, Autocanonizer (the song plays against itself) and Wub Machine (a dubstep remix).
- Seven visualizations: Arc, Classic, Galaxy, Grid, Infinite, Wave and Spiral.
- Tuning controls for the jumps between beats.
- Ten audio modes, such as Nightcore, Vaporwave, 8D Audio and Swing.
- Audio export to an M4A file, in all three playback modes (Local mode only, Android 10 or later).
- Playlists and a sleep timer.
- Chromecast support.
- English, Spanish, Portuguese, German, French and Japanese.
- System, light and dark themes.

## Modes

### Local mode

- No backend is required.
- On the **Home** tab, tap **Add Audio** to pick an audio file from the device.
- Analysis runs fully on-device, then playback uses the native engine/visualization.
- Results are cached in app cache storage and can be cleared from Settings.
- Very long tracks that exceed the app's memory budget are rejected with a
  clear error before analysis starts (the limit scales with the device's
  per-app heap).

### Server mode

- Requires a running [backend API + worker](https://github.com/creightonlinza/forever-jukebox).
- Requires a valid base URL (`http://` or `https://` with a host).
- The **Home** tab shows the All Time, Trending, Recents and Favorites lists. The **Search** tab finds new tracks.
- Favorites can sync through the server.
- You can switch modes later from Settings.

## Verify the Full Release APK

These checks apply to GitHub releases. The Play Store app is signed via Play App Signing.

- **Virus scan:** the release notes link to the VirusTotal report for the APK.
- **Build attestation:** this command proves that GitHub Actions built the APK from this repository.

  ```bash
  gh attestation verify <apk> --repo creightonlinza/forever-jukebox-android
  ```

- **Signing certificate:** this command prints the certificate digest.

  ```bash
  apksigner verify --print-certs <apk>
  ```

  Expected SHA-256 digest:

  ```text
  b530ebfdc17ec2d01a2e9a9dd9dd02ca5d2fe07ae2c6e5f845e7ff41fd78b44d
  ```

## Building from Source

Requires JDK 17 and the Android SDK with NDK and CMake. The NDK version is in
[`app/build.gradle.kts`](app/build.gradle.kts).

1. Fetch the prebuilt Essentia libraries that Local mode needs
   (see [Local Mode Native Dependencies](#local-mode-native-dependencies)):

   ```bash
   ./third_party/essentia/fetch_prebuilt_from_rn_essentia_static.sh
   ```

2. Open this repository root in Android Studio.
3. Build and install a debug APK of the `full` flavor (the `play` flavor is the
   local-only Play Store build):

   ```bash
   ./gradlew installFullDebug
   ```

4. On first launch, choose Local or Server mode.
5. If you choose Server mode, ensure your API/worker are running and set the API base URL (for example `http://10.0.2.2:8000` on the emulator).

## Build Properties

Cast and Play-build feedback are off unless these Gradle properties are set
(`~/.gradle/gradle.properties`, `-P<name>=<value>` or `ORG_GRADLE_PROJECT_<name>`):

- `relayCastBaseUrl`: base URL of your Cast relay.
- `relayCastAppIdFull`, `relayCastAppIdPlay`: Cast receiver app ID for each flavor.
- `feedbackForm`: Play flavor only, in the format of the server's `feedback_form` app-config value.
- `debugFirebaseCollection`: `true` makes a debug build send Crashlytics and Analytics data. Debug builds send none by default.

## Local Mode Native Dependencies

Local mode feature extraction requires native analysis libraries:

- `madmom_beats_port_ffi` is fetched automatically during the Gradle build.
- Essentia must be available for `local_analysis_jni`.

If you see an error about Essentia not being linked into `local_analysis_jni`,
run the fetch script from step 1 of [Building from Source](#building-from-source).

The script populates:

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
