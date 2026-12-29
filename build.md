# ViperFX EQ — Build & Technical Documentation

**ViperFX EQ** is an Android equalizer with sound effects that works without root, written in Kotlin and Jetpack Compose (Material 3). The [README](README.md) describes the app from the user's side; this file is for working on it.

---

## Table of Contents

1. [Project & Platform Identity](#1-project--platform-identity)
2. [Toolchain, SDK & Gradle Configuration](#2-toolchain-sdk--gradle-configuration)
3. [Signing & Build Types](#3-signing--build-types)
4. [Dependencies & Version Catalog](#4-dependencies--version-catalog)
5. [Build, Test & Packaging Commands](#5-build-test--packaging-commands)
6. [Project Directory & Module Architecture](#6-project-directory--module-architecture)
7. [Audio Engines](#7-audio-engines)
8. [Equalizer, Presets, Corrections & Impulse Responses](#8-equalizer-presets-corrections--impulse-responses)
9. [Effects](#9-effects)
10. [Settings, Files & App Rules](#10-settings-files--app-rules)
11. [Permissions & Google Play Compliance](#11-permissions--google-play-compliance)
12. [UI, Theming, Typography & Testing](#12-ui-theming-typography--testing)

---

## 1. Project & Platform Identity

| Property | Value | Source File |
|---|---|---|
| **App Name** | `ViperFX EQ` | `app/src/main/res/values/strings.xml`, `metadata.json` |
| **Root Project Name** | `ViperFX EQ` | `settings.gradle.kts` |
| **Application ID** | `com.aistudio.viperfx.kqvrxm` | `app/build.gradle.kts` |
| **Namespace (`R` class)** | `com.example` | `app/build.gradle.kts` |
| **Version Code / Name** | `1` / `"1.0"` | `app/build.gradle.kts` |
| **Launcher Activity** | `com.example.MainActivity` (single-activity, edge-to-edge dark) | `app/src/main/AndroidManifest.xml` |
| **Foreground Service** | `com.example.audio.ViperDspService` (`mediaPlayback`, `specialUse`, `mediaProjection`) | `app/src/main/AndroidManifest.xml` |

> **Platform Sync Rule**: `app_name` in `strings.xml` and `name` in `metadata.json` are kept synchronized as `ViperFX EQ`. `namespace` remains `com.example` while `applicationId` uniquely identifies builds on devices.

---

## 2. Toolchain, SDK & Gradle Configuration

### Core Versions (`gradle/libs.versions.toml` & `gradle-wrapper.properties`)

| Component | Version | Notes |
|---|---|---|
| **Gradle Wrapper** | `9.3.1` | `gradle-9.3.1-bin.zip` + `foojay-resolver-convention` `1.0.0` |
| **Android Gradle Plugin (AGP)** | `9.1.1` | Built-in Kotlin support (`com.android.application`) |
| **Kotlin / Compose Compiler Plugin** | `2.4.21` | `org.jetbrains.kotlin.plugin.compose` |
| **KSP** | `2.3.14` | `com.google.devtools.ksp` |
| **Secrets Gradle Plugin** | `2.0.1` | Reads `.env` with `.env.example` fallback |
| **Google Services Plugin** | `4.5.0` | `missingGoogleServicesStrategy = WARN` + `googleServices.missing.passthrough=true` |
| **compileSdk** | `36` (`minorApiLevel = 1`) | Android 16 SDK |
| **minSdk** | `24` | Android 7.0+ |
| **targetSdk** | `36` | Full Android 16 runtime permissions & FGS types |
| **Java Target** | `JavaVersion.VERSION_11` | `compileOptions` |
| **JDK for building** | `21` | Robolectric needs it for its Android 16 tests |
| **Compose BOM** | `2024.09.00` | Unified Compose & Material 3 versions |

### Gradle Build Performance & Daemon Flags (`gradle.properties`)

- `org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8`
- `org.gradle.parallel=true`
- `org.gradle.caching=true`
- `org.gradle.configuration-cache=true`
- `org.gradle.workers.max=4`
- `kotlin.compiler.execution.strategy=in-process` (prevents Kotlin compile daemon socket disconnects)
- `android.nonTransitiveRClass=true`
- `kotlin.code.style=official`
- `googleServices.missing.passthrough=true`

### Build Features & Test Options (`app/build.gradle.kts`)

- `buildFeatures`: `compose = true`, `buildConfig = true`
- `testOptions.unitTests.isIncludeAndroidResources = true` (enables Robolectric resource resolution)
- `dependenciesInfo`: `includeInApk = false`, `includeInBundle = true`
- `secrets`: `propertiesFileName = ".env"`, `defaultPropertiesFileName = ".env.example"`, `ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")`. The app needs no keys, but `.env.example` has to exist

---

## 3. Signing & Build Types

Configured in `app/build.gradle.kts`:

### `debug` Build Type (`debugConfig`)
- **Keystore**: `${rootDir}/debug.keystore`
- **Store / Key Password**: `"android"`
- **Key Alias**: `"androiddebugkey"`
- The file is not in git. The task `createMissingDebugKeystore` creates it with Android's standard values if it is missing, so a fresh checkout builds. It never touches an existing file. Apps signed with different keys cannot update each other.

### `release` Build Type (`release`)
- **Keystore**: `System.getenv("KEYSTORE_PATH")` or fallback `${rootDir}/my-upload-key.jks`
- **Store Password**: `System.getenv("STORE_PASSWORD")`
- **Key Password**: `System.getenv("KEY_PASSWORD")`
- **Key Alias**: `"upload"`
- **Flags**: `isCrunchPngs = false`, `isMinifyEnabled = true`, ProGuard rules from `proguard-android-optimize.txt` + `app/proguard-rules.pro`

> Do **not** create or edit `local.properties`; the container provides `ANDROID_SDK_ROOT` automatically. Never modify `debug.keystore` or `signingConfigs`.

---

## 4. Dependencies & Version Catalog

### Active Production Dependencies
- **Jetpack Compose & Material 3** (`androidx-compose-bom` `2024.09.00`):
  - `androidx-compose-ui`, `androidx-compose-ui-graphics`, `androidx-compose-ui-tooling-preview`
  - `androidx-compose-material3`
  - `androidx-compose-material-icons-core`, `androidx-compose-material-icons-extended`
- **AndroidX Core & Lifecycle**:
  - `androidx-core-ktx` (`1.18.0`)
  - `androidx-activity-compose` (`1.10.1`)
  - `androidx-lifecycle-runtime-ktx`, `androidx-lifecycle-runtime-compose`, `androidx-lifecycle-viewmodel-compose` (`2.8.7`)
- **Persistence & Concurrency**:
  - `androidx-datastore-preferences` (`1.1.7`)
  - `kotlinx-coroutines-core`, `kotlinx-coroutines-android` (`1.10.2`)

### Active Test & Debug Dependencies
- **Unit & Robolectric Testing**:
  - `junit` (`4.13.2`)
  - `androidx-junit` (`1.3.0`), `androidx-core` (`1.6.1`)
  - `kotlinx-coroutines-test` (`1.10.2`)
  - `robolectric` (`4.16.1`)
  - `androidx-compose-ui-test-junit4`
- **Device Testing**:
  - `androidx-runner`, `androidx-junit`, `androidx-espresso-core`, `androidx-compose-ui-test-junit4`
- **Debug Tooling**:
  - `androidx-compose-ui-tooling`, `androidx-compose-ui-test-manifest`

*(Optional libraries such as Room `2.7.0`, Firebase BOM `35.1.0`, Navigation Compose `2.8.9`, Coil `2.7.0`, Retrofit `2.12.0`, Moshi `1.15.2`, CameraX `1.5.0`, and Credential Manager `1.5.0` remain commented out in `app/build.gradle.kts` to minimize APK size.)*

---

## 5. Build, Test & Packaging Commands

Run commands from the project root using the Gradle wrapper:

```bash
# Assemble Debug APK (outputs to app/build/outputs/apk/debug/app-debug.apk)
./gradlew :app:assembleDebug

# Run all JVM + Robolectric + DSP unit tests
./gradlew :app:testDebugUnitTest

# Assemble Release APK (requires release keystore env vars or my-upload-key.jks)
./gradlew :app:assembleRelease

# Build Play Store Android App Bundle (.aab)
./gradlew :app:bundleRelease

# Run Android Lint checks
./gradlew :app:lintDebug
```

### On a device

```bash
# The tests in app/src/androidTest, on a connected phone or emulator
./gradlew :app:connectedDebugAndroidTest
```

> **Careful**: Gradle removes the debug app after these tests, and its settings with it. Use an emulator, or save a backup in the app first.

> **Note**: The AI Studio container has no emulator and no `adb`. There, use `:app:assembleDebug`, `:app:testDebugUnitTest` and `:app:lintDebug`. GitHub runs the same three for every push to `main` and every pull request (`.github/workflows/build.yml`).

---

## 6. Project Directory & Module Architecture

```
/
├── README.md                                 # The app from the user's side
├── build.md                                  # This file
├── metadata.json                             # AI Studio app metadata
├── .env.example                              # Default file of the Secrets plugin; no keys needed
├── .github/workflows/build.yml               # Tests, lint and debug build on GitHub
├── build.gradle.kts, settings.gradle.kts     # Plugins, repositories, rootProject.name
├── gradle.properties, gradle/libs.versions.toml
└── app/
    ├── build.gradle.kts                      # Android config, signing, dependencies
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── assets/licenses/              # Licence texts of the fonts
        │   └── java/com/example/
        │       ├── MainActivity.kt           # The only screen; also opened by "Equalizer" in music apps
        │       ├── model/
        │       │   ├── AudioModels.kt        # DspConfig, AppSettings, equalizer modes, all enums
        │       │   └── PresetCatalog.kt      # Built-in presets, corrections and impulse responses
        │       ├── data/
        │       │   ├── StoredState.kt        # Everything the app remembers, and changes that touch several parts
        │       │   ├── DspRepository.kt      # DataStore: load and save
        │       │   ├── ConfigJson.kt         # Settings as JSON and back, with every value checked
        │       │   ├── ImportParsers.kt      # WAV / IRS, .vdc, AutoEq, Equalizer APO, tables
        │       │   ├── ImpulseStore.kt       # Folder with imported impulse responses
        │       │   ├── BackupFile.kt, ProfileBundle.kt   # .viperfx files
        │       │   ├── FileImportHelper.kt   # Opens files the user has picked
        │       │   └── InstalledApps.kt      # List for the app rules
        │       ├── audio/
        │       │   ├── ViperEngineHolder.kt  # AudioGraph: the parts that exist once per process, connected
        │       │   ├── DspController.kt      # All settings; decides which sound is in use
        │       │   ├── OutputMonitor.kt, AudioOutput.kt  # Which output plays
        │       │   ├── ViperAudioEngine.kt   # Other apps: listens to Android, reports the state
        │       │   ├── EngineDiagnostics.kt  # What the System tab and the notification say
        │       │   ├── PcmDspProcessor.kt    # In-app signal chain
        │       │   ├── HybridAudioPlayer.kt, MediaControls.kt    # Player: audio focus, lock screen, headset buttons
        │       │   ├── ViperDspService.kt    # Foreground service and notification
        │       │   ├── ViperTileService.kt, BootReceiver.kt
        │       │   ├── dsp/                  # Signal processing without Android classes
        │       │   ├── hal/                  # Android's effects on other apps
        │       │   └── player/               # Decoding, playback thread, output, demo, capture
        │       └── ui/
        │           ├── ViperApp.kt           # Header, tabs, undo and comparison bars, player bar
        │           ├── ViperViewModel.kt     # Files; the sound itself is in DspController
        │           ├── components/           # Response graph, faders, cards, player bar
        │           ├── screens/              # Equalizer, FX Rack, Profiles, System
        │           └── theme/
        ├── test/                             # Tests that run without a device
        └── androidTest/                      # Tests for a phone or emulator
```

The rules behind it:

- **One curve.** `dsp/ToneCurve.kt` is the only place that decides how loud each frequency should be. Both engines, the graph, automatic headroom and the comparison at equal loudness read it, so they cannot drift apart. A new tone effect belongs there.
- **One owner.** `DspController` holds the settings for the whole process. Screen, service, tile and notification are equal users of it, so everything works while the app is closed.
- **Logic without Android.** `dsp/`, `hal/HalPlan.kt`, `hal/HalDirector.kt`, `player/PlayerCore.kt`, `DspController.kt` and the parsers have no Android classes and are tested on the JVM.

---

## 7. Audio Engines

### Other apps (`ViperAudioEngine`, `hal/`)

Android offers apps without root one way to change the sound of others: its audio effects. They attach to an audio session; session 0 is the mix of everything.

- **`HalDirector`** decides which sessions get which effects.
  - *All apps at once* (default): one chain on session 0. If the phone refuses it, the app works per session instead.
  - *Per app*: one chain for every session that an app announces with `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION`, with the sound of its rule. At most 3 sessions per app and 8 in total are kept, because some players never close theirs.
  - If another equalizer takes an effect over, the app tries three times to get it back, 2.5 s apart. After that it waits until the user changes something.
  - While the built-in player plays, the effect on session 0 is off, so nothing is processed twice.
- **`AndroidHalChainFactory`** builds the best chain the phone allows: `DynamicsProcessing` with two equalizer stages, then with one, then the simple `Equalizer` (Android 7 and 8, and phones that refuse the others).
- **`HalLayout`** divides the frequency range. `DynamicsProcessing` cuts the sound into blocks and can only change whole frequency steps ("bins") of a block; a band without a bin does nothing. So the bands follow the bins in the bass and are a sixth of an octave wide above. That is more than the 32 bands per stage that can be relied on, so the first stage shapes the whole range and the second one adds the detail in the treble.
- **`HalPlan`** holds the numbers for the effect: band gains for both channels, input gain, compressor, limiter.

| Precision (System tab) | Block | Added delay at 48 kHz |
|---|---|---|
| Low delay | 10 ms | 5 ms |
| Balanced (default) | 42 ms | 21 ms |
| Most accurate | 85 ms | 64 ms |

The delays were measured with Android 13's own effect library. Phone makers may ship a different one.

Surround uses the phone's `Virtualizer` on headphones if it works there, otherwise a slight difference between the left and right equalizer. Reverb uses `PresetReverb`, only per app: Android does not connect it to session 0.

### Built-in player (`HybridAudioPlayer`, `player/`, `PcmDspProcessor`)

- `FileSource` decodes with the phone's decoders, in 32-bit float where they offer it. Files play at their own rate; `StreamResampler` helps out if the phone does not offer it. More than two channels are mixed down.
- `PlayerCore` runs every playback on its own thread; nothing on it waits for the user interface, and the signal chain allocates nothing. `AudioTrackSink` writes 32-bit float, or 16 bit with dither if there is no float output. The buffer holds about 120 ms, so a moved slider is heard almost at once.
- `HybridAudioPlayer` adds audio focus (pause during a call, quieter during a navigation prompt) and pauses when headphones are unplugged. `MediaControls` is the media session.
- `PcmDspProcessor` calculates in double precision at any rate up to 192 kHz. With everything off, samples pass bit for bit. New settings are prepared as a `DspPlan` on another thread and then blended in, without clicks.

Order of the stages: headroom → tone curve (parametric EQ, headphone correction, sliders, tone effects) → dynamic EQ → harmonics → impulse response → tube → amplifier → modulation → surround → crossfeed → reverb → multiband compressor → automatic gain → FET compressor → output gain and balance → limiter.

Neighbouring bell filters add up, so ten sliders at +6 dB would not give +6 dB. `GraphicBank` therefore solves for the filter gains whose *sum* is the curve that was drawn.

### Capture mode (`CaptureSource`, Android 10 and later, experimental)

Takes the sound of one app with Android's playback capture, silences the original with an effect of its own and plays the processed sound. Apps can forbid the capture; Android then delivers silence. The original is therefore only silenced after something has been heard, and the user gets a message if nothing arrives.

### Level

- *Auto Headroom* lowers everything by the **highest point** of the complete curve, so a boost alone can never clip.
- The limiter in the player looks ahead and turns the level down instead of cutting peaks off. Both the limiter and Auto Headroom can be switched off separately.
- `EffectIntensity.MODERATE` is exactly 1.0×: the dB on a control are the dB you get.
- Defaults are neutral. A new installation does not change the sound until the user does.

---

## 8. Equalizer, Presets, Corrections & Impulse Responses

### Equalizer modes (`EqMode`)

Switching keeps the curve (`EqBands.resampleCurve`).

| Mode | Range |
|---|---|
| 10-Band | 31 Hz – 16 kHz |
| 15-Band | 25 Hz – 16 kHz |
| 20-Band | 31 Hz – 16 kHz |
| 25-Band | 20 Hz – 16 kHz |
| 31-Band | 20 Hz – 20 kHz |
| Dynamic | 10 bands with threshold, attack and release: a band is turned down while it is louder than its threshold |
| Parametric | Up to 24 filters: bell, low and high shelf, low and high pass, notch, with a preamp |

The names of the constants (`FIR_10`, `IIR_15`, …) are stored on users' phones, so they stay, although `FIR_10` never was a FIR filter.

### Built in (`PresetCatalog`)

- **32 presets** in four categories.
- **15 headphone corrections**, tuned by ear. They are not based on measurements, and the app says so.
- **6 impulse responses**, calculated by `SyntheticImpulses`. They are not recordings.

### Import (`ImportParsers.kt`)

A file that cannot be read is refused with a reason. Nothing is made up.

| Files | What is kept |
|---|---|
| AutoEq `ParametricEQ.txt`, Equalizer APO | Every filter with type, frequency, gain and Q, and the preamp |
| `GraphicEQ.txt`, tables with frequency and gain | Every point of the curve |
| ViPER `.vdc` | Every filter section for 44.1 and 48 kHz |
| `.irs`, `.wav` impulse responses | PCM 8 to 32 bit and float; 1, 2 or 4 channels (true stereo); up to 4 s, at any rate |

---

## 9. Effects

"Full" means that other apps get the same as the in-app chain (player and capture mode). Where Android offers much less, the card of the effect says so.

| Group | Effects | In other apps |
|---|---|---|
| **Tone** | Dynamic System, Classic Sound Enhancers (seven; two of them widen the stereo image) | Full. The wideners use the simple surround below |
| | ViPER Bass, ViPER Clarity, Spectrum Extension, Tube Simulator, AnalogX | Their tone, without the added overtones |
| **Spatial & FX** | Field Surround, Headphone Surround+, Differential Surround, 3-Band Stereo Imager | One simple surround for all of them |
| | Reverberation | The phone's reverb, only per app |
| | Special Modulation FX, true convolution | No (the tone of a built-in impulse response is approximated) |
| **Dynamics** | Output Limiter, 5-Band Multiband Compressor, Dynamic EQ | Full, with Android's compressor and limiter |
| | Playback Gain Control | A slow compressor, unless the multiband compressor or the dynamic equalizer is on |
| | FET Compressor | A fast compressor |
| | Cure Tech+ | The softer treble, without crossfeed |
| | Speaker Optimization | Full, only on the phone's speaker |
| | Output gain, balance, Auto Headroom | Full |

---

## 10. Settings, Files & App Rules

- **DataStore `viperfx_pro_store`** (`DspRepository`): one JSON text per part. The keys are those of version 1, so its settings are taken over.
  - `route_cfg_v2_<OUTPUT>`: the sound for `HEADSET`, `BLUETOOTH`, `SPEAKER` and `USB_DAC` (USB, HDMI, line out and docks)
  - `custom_presets_json`, `custom_ddcs_json`, `custom_convolvers_json`, `per_app_rules_json`
  - `settings_v1_json`: settings of the phone, not of one output
- `ConfigJson` never trusts what it reads. A missing or impossible value becomes the neutral default, and every number is kept within its range. If the settings cannot be read at all, the app says so and does not overwrite them.
- Imported impulse responses are files in `files/irs/`; settings refer to them by name.
- **`.viperfx` files** (`BackupFile`) are ZIP archives with `data.json` and the impulse responses in `irs/`. The same format holds one shared profile or a complete backup.
- **Android's own backup** contains the settings. Impulse responses are only copied directly from phone to phone, because Android drops a cloud backup of more than 25 MB completely.
- **App rules** are a layer on top of the profile of the output. They end when the app closes its audio session, never change the user's profile and never touch the power switch. There are none by default. With one effect for everything, the rule of the app that started last applies.
- **Files** are opened and saved with the system's file picker, without a storage permission.

---

## 11. Permissions & Google Play Compliance

| Permission | Type | Purpose |
|---|---|---|
| `MODIFY_AUDIO_SETTINGS` | Install time | Attach effects to the sound of other apps |
| `FOREGROUND_SERVICE` | Install time | Keep working in the background, if the user wants that |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Install time | While the built-in player plays |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Install time | While only the equalizer works. It plays nothing itself, and Android 15 does not let a `mediaPlayback` service start with the phone |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Install time | Capture mode |
| `RECORD_AUDIO` | Asked for when capture mode is turned on | Android counts captured sound as a recording. Nothing is stored |
| `POST_NOTIFICATIONS` | Asked for when the background mode is turned on (Android 13+) | Notification with bypass, next preset and stop. Everything works without it, too |
| `RECEIVE_BOOT_COMPLETED` | Install time | Start with the phone, off by default |

- There is no `INTERNET` permission and no storage permission.
- `<queries>` lists apps with a launcher icon, for choosing one in the app rules.
- Before publishing on Google Play: the console asks to justify the `specialUse` and `mediaProjection` service types. The reason for `specialUse` is in the manifest (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`).

---

## 12. UI, Theming, Typography & Testing

### Visual Design & Layout
- **Studio Obsidian Palette (`Color.kt`, `Theme.kt`)**:
  - Surfaces: `#0B0D10` (`ViperObsidian`), `#12161C` (`ViperRack`), `#1A2029` (`ViperPanel`), `#222A35` (`ViperSlot`)
  - Accents: `#00E676` (`ViperEmerald`), `#FFB300` (`ViperAmber`), `#26C6DA` (`ViperCyan`), `#FF5252` (`ViperCoral`)
- **Bundled fonts (`Type.kt`, `res/font/`)**: Space Grotesk, Inter and JetBrains Mono, all under the SIL Open Font License.
- **Navigation (`ViperApp.kt`)**: four tabs (`Equalizer`, `FX Rack`, `Profiles`, `System`), as a bar below 600 dp and as a rail at the side above.
- **Gestures**: up and down always scrolls. A swipe sideways on the graph draws the curve; only the handle of a slider can be dragged.
- **Accessibility**: sliders, graph, chips and switches tell TalkBack their name, value and state and can be changed with it.
- **Test tags**: buttons, switches, tabs and dialogs have a `Modifier.testTag(...)` in `snake_case`, for example `master_power_button`, `nav_equalizer`, `nav_fx_rack`, `nav_profiles`, `nav_system`, `save_preset_button`, `flatten_eq_button`.

### Tests without a device (`app/src/test/java/com/example/`)

| Files | What they check |
|---|---|
| `audio/dsp/*`, `PcmDspProcessorTest` | The sound itself: test tones go through the chain, and level, distortion, noise, delay and clicks are measured |
| `audio/hal/*` | Which session gets which effect, and the numbers for Android's effect |
| `audio/player/*` | Playback with artificial files and outputs: queue, seeking, errors, end of a file |
| `audio/DspControllerTest` | Profiles, app rules, undo, comparison, saving |
| `audio/AudioGraphTest` | The parts together on Robolectric: background service, tile, start with the phone, notification |
| `data/*` | File formats, damaged files, backup, settings of version 1 |
| `ui/*` | The screens on Robolectric (Android 16): gestures, TalkBack, dialogs, and that no text is cut off at 360 and 320 dp, in landscape and with large letters |

### Tests on a device (`app/src/androidTest/java/com/example/`)

- `DeviceAudioTest`: real effects, decoders (MP3, AAC, FLAC, Vorbis, Opus) and the player.
- `DeviceScreenTest`: dialogs with text fields. Robolectric never finishes drawing these, so they are missing from the tests above.
