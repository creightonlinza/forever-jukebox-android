# Third-Party Licenses

Forever Jukebox Android (the "app") is licensed under the GNU Affero General
Public License v3.0 (see [`LICENSE`](LICENSE)). It bundles or links the
third-party components listed below. This file documents their licenses and
attributions.

The app is distributed free of charge with **no advertising and no purchases**.
This non-commercial nature is relevant to the madmom terms noted below.

---

## Native audio analysis (bundled in the app binary)

### Essentia — GNU AGPLv3

- **Use:** Statically linked into the `local_analysis_jni` native library for
  on-device feature extraction (MFCC, HPCP, RMS).
- **License:** GNU Affero General Public License v3.0. Because Essentia is
  statically linked, the entire app is a derivative work and is itself released
  under AGPLv3.
- **License text:** [`third_party/essentia/LICENSES/ESSENTIA-AGPLv3.txt`](third_party/essentia/LICENSES/ESSENTIA-AGPLv3.txt)
- **Upstream:** <https://essentia.upf.edu/> · <https://github.com/MTG/essentia>
- **Prebuilt source:** static libraries fetched from
  `https://github.com/deeeed/rn-essentia-static` (commit
  `476d5cfa763ad8950bf91f876788e7d6739fdecc`). The fetch script writes the
  source and commit to `third_party/essentia/prebuilt/active/SOURCE.txt`.
- Copyright © Music Technology Group, Universitat Pompeu Fabra.

### Beat detection: `madmom-beats-port` + madmom models

- **Use:** Beat and downbeat detection in local mode, via the
  `madmom_beats_port_ffi` shared library and the bundled bidirectional-LSTM
  model files (`app/src/main/assets/madmom_beats_port_models/downbeats_blstm.json`
  and `downbeats_blstm_weights.npz`).
- **Port code/runtime (the `.so`):** BSD 2-Clause. Source:
  <https://github.com/creightonlinza/madmom-beats-port> (v5.0.0). The runtime
  includes portions derived from upstream `madmom`, also under BSD 2-Clause,
  NumPy's float32 `tanh` (BSD 3-Clause), and the `libm` Rust crate (MIT).
  License map and notices:
  [`third_party/madmom_beats_port_ffi/LICENSE`](third_party/madmom_beats_port_ffi/LICENSE),
  [`third_party/madmom_beats_port_ffi/NOTICE`](third_party/madmom_beats_port_ffi/NOTICE),
  and
  [`third_party/madmom_beats_port_ffi/LICENSES/THIRD_PARTY.md`](third_party/madmom_beats_port_ffi/LICENSES/THIRD_PARTY.md).
- **Bundled models:** Exported from
  [`madmom_models`](https://github.com/CPJKU/madmom_models) and licensed
  **Creative Commons Attribution-NonCommercial-ShareAlike 4.0 (CC BY-NC-SA 4.0)**.
  The models **may not be used for commercial purposes**; Forever Jukebox is
  non-commercial (no ads, no purchases) and relies on this. Attribution:
  Institute of Computational Perception, Johannes Kepler University Linz (CPJKU).
  Commercial licensing inquiries: Gerhard Widmer
  (<http://www.cp.jku.at/people/widmer/>).
- **Upstream madmom:** <https://github.com/CPJKU/madmom>. Portions of
  `madmom-beats-port` are a Rust port / derivative work of upstream `madmom`;
  its BSD 2-Clause notice applies to redistributed source and binaries.
- **Citation:** Böck, Korzeniowski, Schlüter, Krebs, Widmer, "madmom: a new
  Python Audio and Music Signal Processing Library," ACM Multimedia 2016.

### SpeexDSP (resampler subset) — BSD 3-Clause

- **Use:** Sample-rate conversion feeding Essentia/madmom (vendored subset of
  the SpeexDSP resampler).
- **License text:** [`third_party/speexdsp/LICENSES/SPEEXDSP-BSD.txt`](third_party/speexdsp/LICENSES/SPEEXDSP-BSD.txt)
- **Upstream:** <https://gitlab.xiph.org/xiph/speexdsp>
- Copyright © 2002–2008 Xiph.org Foundation, Jean-Marc Valin, Analog Devices
  Inc., and the Commonwealth Scientific and Industrial Research Organisation
  (CSIRO).

### Rubber Band Library — GPL v2 or later

- **Use:** Time-stretching half-beats for the Swing audio mode and slices for
  the Wub Machine play mode (vendored single-file build of Rubber Band 3.3.0).
- **License text:** [`third_party/rubberband/LICENSES/RUBBERBAND-GPL.txt`](third_party/rubberband/LICENSES/RUBBERBAND-GPL.txt)
- **Upstream:** <https://breakfastquay.com/rubberband/>
- Copyright © 2007–2023 Particular Programs Ltd.

### Wub Machine samples — MIT

- **Use:** The dubstep sample beds behind the Wub Machine play mode
  (`app/src/main/assets/wubmachine/dubstep/`), decoded on device and mixed
  under the time-stretched track. The arrangement is a port of the Wub Machine
  remixer.
- **License:** MIT. License text:
  [`app/src/main/assets/wubmachine/LICENSE`](app/src/main/assets/wubmachine/LICENSE)
- **Upstream:** <https://github.com/psobot/wub-machine>
- Copyright © 2009-2015 Peter Sobot.

---

## Libraries (Maven dependencies)

### Apache License 2.0

- **Google Oboe** (`com.google.oboe:oboe`) — low-latency audio engine.
  Copyright © Google LLC.
- **AndroidX / Jetpack & Jetpack Compose** (`androidx.*`, including
  `core-ktx`, `activity-compose`, `compose.ui`, `compose.material3`,
  `compose.material`, `compose.runtime`, `lifecycle-*`, `datastore-preferences`,
  `media3-session`, `mediarouter`). Copyright © The Android Open Source Project.
- **Material Components for Android** (`com.google.android.material:material`).
  Copyright © Google LLC.
- **OkHttp** (`com.squareup.okhttp3:okhttp`). Copyright © Square, Inc.
- **Coil** (`io.coil-kt.coil3:coil-compose`, `coil-network-okhttp`).
  Copyright © Coil Contributors.
- **Reorderable** (`sh.calvin.reorderable:reorderable`), drag-to-reorder lists.
  Copyright © Calvin Liang.
- **kotlinx.serialization** and **kotlinx.coroutines**
  (`org.jetbrains.kotlinx:*`). Copyright © JetBrains s.r.o. and contributors.
- **Google Play services – Cast framework**
  (`com.google.android.gms:play-services-cast-framework`), distributed under the
  Google Play Services SDK terms; bundled third-party notices ship within the
  AAR. Copyright © Google LLC.
- **Firebase Android SDK** (`com.google.firebase:firebase-crashlytics`,
  `firebase-crashlytics-ndk`, `firebase-analytics`) — crash reporting and
  diagnostics analytics. Open-source components are Apache-2.0; Google-hosted
  service components are distributed under the Google APIs / Firebase terms,
  with bundled notices inside the AARs. Copyright © Google LLC. Note: these
  SDKs collect crash and device diagnostic data; see the app's Play Data
  Safety disclosure / privacy policy.

---

## Notes

- Full, authoritative license texts for the Maven dependencies are distributed
  within their respective artifacts (e.g. `META-INF/.../LICENSE.txt` and
  `third_party_licenses.txt` inside the AARs).
- The Google Play–distributed build excludes server/remote functionality; this
  notice covers components present in both the `full` and `play` builds unless
  stated otherwise.
