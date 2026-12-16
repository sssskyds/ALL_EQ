# ViperFX EQ — Build & Technical Documentation

**ViperFX EQ** is a non-root Android audio equalizer, ViPER4Android-inspired DSP suite, Hi-Res 32-bit floating-point PCM processor, and **iQOO 13 Dynamic Light (Monster Halo RGB)** music visualizer built with Kotlin and Jetpack Compose (Material 3).

---

## Table of Contents

1. [Project & Platform Identity](#1-project--platform-identity)
2. [Toolchain, SDK & Gradle Configuration](#2-toolchain-sdk--gradle-configuration)
3. [Signing & Build Types](#3-signing--build-types)
4. [Dependencies & Version Catalog](#4-dependencies--version-catalog)
5. [Build, Test & Packaging Commands](#5-build-test--packaging-commands)
6. [Project Directory & Module Architecture](#6-project-directory--module-architecture)
7. [Audio DSP Engine & Non-Root Pipeline](#7-audio-dsp-engine--non-root-pipeline)
8. [Equalizer, Presets, ViPER-DDC & Convolver](#8-equalizer-presets-viper-ddc--convolver)
9. [Complete FX Modules & Tone/Spatial/Dynamics Catalog](#9-complete-fx-modules--tonespatialdynamics-catalog)
10. [iQOO 13 Dynamic Light (Monster Halo RGB) Integration](#10-iqoo-13-dynamic-light-monster-halo-rgb-integration)
11. [Persistence, File Import & Per-App Profiles](#11-persistence-file-import--per-app-profiles)
12. [Permissions & Google Play Compliance](#12-permissions--google-play-compliance)
13. [UI, Theming, Typography & Testing](#13-ui-theming-typography--testing)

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
| **Foreground Service** | `com.example.audio.ViperDspService` (`mediaPlayback`) | `app/src/main/AndroidManifest.xml` |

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
- `secrets`: `propertiesFileName = ".env"`, `defaultPropertiesFileName = ".env.example"`, `ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")`

---

## 3. Signing & Build Types

Configured in `app/build.gradle.kts`:

### `debug` Build Type (`debugConfig`)
- **Keystore**: `${rootDir}/debug.keystore`
- **Store / Key Password**: `"android"`
- **Key Alias**: `"androiddebugkey"`

### `release` Build Type (`release`)
- **Keystore**: `System.getenv("KEYSTORE_PATH")` or fallback `${rootDir}/my-upload-key.jks`
- **Store Password**: `System.getenv("STORE_PASSWORD")`
- **Key Password**: `System.getenv("KEY_PASSWORD")`
- **Key Alias**: `"upload"`
- **Flags**: `isCrunchPngs = false`, `isMinifyEnabled = false`, ProGuard rules from `proguard-android-optimize.txt` + `app/proguard-rules.pro`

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

> **Note**: In the cloud container environment, there is no local emulator or `adb` access; verification uses `:app:assembleDebug` and `:app:testDebugUnitTest` (JVM + Robolectric).

---

## 6. Project Directory & Module Architecture

```
/
├── build.gradle.kts                          # Top-level plugin declarations
├── settings.gradle.kts                       # Repository management & rootProject.name
├── gradle.properties                         # Daemon memory, parallel/config-cache, in-process Kotlin
├── metadata.json                             # AI Studio app metadata
├── build.md                                  # This build & technical reference
├── gradle/libs.versions.toml                 # Centralized Version Catalog
└── app/
    ├── build.gradle.kts                      # Android app config, signing, dependencies
    ├── proguard-rules.pro                    # Keep/optimization rules
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml           # Permissions, MainActivity, ViperDspService
        │   ├── java/com/example/
        │   │   ├── MainActivity.kt           # Edge-to-edge host + ViperFxTheme
        │   │   ├── model/
        │   │   │   ├── AudioModels.kt        # Enums, DspConfig, EqBands resampling, Halo telemetry
        │   │   │   └── PresetCatalog.kt      # 32 presets, 15 DDC profiles, 6 Convolvers, per-app rules
        │   │   ├── data/
        │   │   │   ├── DspRepository.kt      # DataStore persistence (per-route JSON serialization)
        │   │   │   └── FileImportHelper.kt   # SAF .vdc / .irs / .wav parser & audio metadata reader
        │   │   ├── audio/
        │   │   │   ├── ViperAudioEngine.kt   # Non-root AudioEffect HAL engine (priority 1000)
        │   │   │   ├── PcmDspProcessor.kt    # Zero-allocation 32-bit float studio DSP engine
        │   │   │   ├── HybridAudioPlayer.kt  # Hi-Res 48/96/192 kHz 32F player & Audition Synth
        │   │   │   ├── IqooDynamicLightController.kt # iQOO 13 App Notification Beat Mode + Halo RGB
        │   │   │   └── ViperDspService.kt    # Persistent ForegroundService (mediaPlayback) & Holder
        │   │   └── ui/
        │   │       ├── ViperViewModel.kt     # Unidirectional StateFlow + live DSP bindings
        │   │       ├── ViperApp.kt           # Adaptive NavigationBar / NavigationRail shell & header
        │   │       ├── components/
        │   │       │   ├── EqVisualizers.kt          # Spectrum analyzer, live spline EQ, vertical faders
        │   │       │   ├── HaloRgbVisualizerCanvas.kt# 60-FPS Monster Halo RGB custom Canvas
        │   │       │   └── StudioRackComponents.kt   # Hardware rack cards, switches, sliders, meters
        │   │       ├── screens/
        │   │       │   ├── EqualizerScreen.kt # Hi-Res player, EQ mode picker, faders/spline, Bass/Clarity
        │   │       │   ├── FxRackScreen.kt    # DDC, Convolver, Tone, Spatial, Reverb, Dynamics, Gate
        │   │       │   ├── HaloVisualizerScreen.kt # iQOO 13 Dynamic Light setup, beat triggers, patterns
        │   │       │   └── ProfilesScreen.kt  # 32 presets, custom saves, .vdc/.irs import, per-app & diag
        │   │       └── theme/
        │   │           ├── Color.kt           # Studio Obsidian palette tokens
        │   │           ├── Theme.kt           # Material 3 Dark/Light color schemes
        │   │           └── Type.kt            # Bundled Space Grotesk, Inter, JetBrains Mono scales
        │   └── res/
        │       ├── font/                      # space_grotesk.ttf, inter.ttf, jetbrains_mono.ttf
        │       ├── mipmap-anydpi-v26/         # Adaptive launcher icons (ic_launcher, ic_launcher_round)
        │       ├── drawable/                  # Adaptive foreground & background layers
        │       └── values/                    # strings.xml, colors.xml, themes.xml
        └── test/java/com/example/
            ├── PcmDspProcessorTest.kt         # Runtime EQ boost/cut, channel pan, ViPER Bass RMS checks
            ├── ExampleRobolectricTest.kt      # Robolectric SDK 36 context & resources test
            └── ExampleUnitTest.kt             # Baseline JVM arithmetic verification
```

---

## 7. Audio DSP Engine & Non-Root Pipeline

ViperFX EQ uses a **dual-path, glitch-free, zero-double-processing architecture** tailored for unrooted Android 7–16 devices (including OriginOS / FuntouchOS on iQOO 13):

### Path A: In-App Hi-Res 32-bit Floating-Point PCM Engine (`HybridAudioPlayer` + `PcmDspProcessor`)
Used when playing local lossless/Hi-Res files (`FLAC`, `WAV`, `AAC`, `MP3`, `OGG`, etc. via `MediaExtractor` + `MediaCodec`) or the built-in **Hi-Res Studio Audition Synth**:

- **Real-Time Thread**: Dedicated single-thread executor running at `Process.THREAD_PRIORITY_URGENT_AUDIO` (`ViperHiResAudioThread`).
- **32-bit IEEE Float Output (`HiResAudioQuality`)**:
  - `STUDIO_48K_32F`: **48 kHz • 32-bit Float** (`3.07 Mbps` uncompressed stereo PCM bus)
  - `HIRES_96K_32F`: **96 kHz • 32-bit Float Hi-Res** (`6.14 Mbps`, default)
  - `ULTRA_192K_32F`: **192 kHz • 32-bit Float Master** (`12.29 Mbps`)
- **Glitch Prevention**:
  - Hardware-safe `AudioTrack` ring buffer (`~110 ms` / `4×` `minBufferSize`) prevents underruns while keeping slider response snappy.
  - Zero runtime heap allocations in `PcmDspProcessor.processStereoFloat()` (pre-allocated biquad arrays, delay lines, FIR convolution rings, FFT/Goertzel bins, and reverb comb/all-pass buffers).
  - Automatic `ENCODING_PCM_FLOAT` → `16-bit PCM` OEM fallback if a device DAC rejects float PCM.
  - Synchronized `trackLock` guards `AudioTrack.write` against teardown/restart races.
- **No Double-Processing**: Whenever `HybridAudioPlayer` starts, it notifies `ViperAudioEngine.setLocalPcmBusActive(true)`, bypassing redundant HAL effects on the local `AudioTrack` session so DSP runs once in clean 32-bit float.

### Path B: System-Wide Non-Root AudioEffect HAL (`ViperAudioEngine`)
For external media apps (Spotify, YouTube Music, Apple Music, Tidal, local players):

- **Session Attachment**: Listens for `AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` / `CLOSE_AUDIO_EFFECT_CONTROL_SESSION` to attach directly to external playback sessions, or falls back to **Global Output Mix (`sessionId = 0`)** when `globalMixMode = true`.
- **Priority Ownership & Control Recovery**: Allocates effects at `AUDIO_EFFECT_PRIORITY = 1000` (overriding default OEM priority `0` effects like DeepX/Monster Sound) and calls `recoverControlIfNeeded()` whenever `hasControl()` returns false.
- **API 28+ `DynamicsProcessing` (31-Band Fixed ISO Grid)**:
  - Uses 31 fixed bands (`FIXED_HW_FREQS_31` from `20 Hz` to `20 kHz`) with **true geometric upper cutoff frequencies** (`sqrt(f[i] * f[i+1])`) so every band maps cleanly to its center pitch.
  - Keeps `PostEq`, `Mbc`, and `Limiter` enabled with transparent unity defaults (`0 dB` gain / `1.0` ratio) when bypassed—avoiding Qualcomm/Vivo HAL pipeline resets and crackling when toggling modules.
  - Applies instant incremental changes via `setPostEqBandAllChannelsTo()`, `setMbcBandAllChannelsTo()`, and per-channel `setInputGainbyChannel(0/1)`.
- **Legacy HAL Chain (Fallback / Spatial / Reverb)**: `Equalizer`, `BassBoost`, `Virtualizer`, `LoudnessEnhancer`, and `PresetReverb`.
- **Zero-Delay Runtime Dispatch**: Runs on a dedicated `ViperAudioFxThread` (`THREAD_PRIORITY_AUDIO`). First slider/toggle changes apply immediately (`0 ms`), with `16 ms` (`SLIDER_COALESCE_MS`) batching only during continuous drags—no OFF/ON cycling required.

### Headroom & Route Protection
- `autoHeadroomProtection` computes positive boost peak across EQ, DDC, Bass, Clarity, and Enhancers and applies transparent attenuation (`10^(-excess * 0.35 / 20)`) before the saturation/limiter stages.
- `AudioDeviceCallback` auto-detects **Wired Headset**, **Bluetooth Audio**, **Device Speaker**, and **USB Audio DAC**, automatically switching to each route's stored `DspConfig` when `autoSwitchRoute = true`.

---

## 8. Equalizer, Presets, ViPER-DDC & Convolver

### 6 Selectable EQ Modes (`EqMode`)
Switching modes preserves the active curve via logarithmic frequency interpolation (`EqBands.resampleCurve`):

1. **10-Band FIR** (`31 Hz – 16 kHz`)
2. **15-Band IIR** (`25 Hz – 16 kHz`)
3. **20-Band Plus** (`31 Hz – 16 kHz`)
4. **25-Band Pro** (`20 Hz – 16 kHz`)
5. **31-Band ISO** (`20 Hz – 20 kHz`)
6. **10-Band Dynamic EQ** (adds per-band `thresholdDb`, `attackMs`, `releaseMs` envelope compression/expansion)

### Built-In Catalog (`PresetCatalog`)
- **32 Curated Presets** across categories: `STUDIO`, `BASS`, `VOCAL`, `GENRE`, plus user-saved `CUSTOM` presets.
- **15 Built-In ViPER-DDC Headphone Profiles**: Covers iQOO TWS, Vivo, Sony WH-1000XM5, Sennheiser HD600/HD650, Apple AirPods Pro 2, Moondrop Blessing 3, KZ ZSN Pro X, Beyerdynamic DT770/DT990, Audio-Technica ATH-M50x, and Harman IE targets.
- **Custom `.vdc` Import (`FileImportHelper.importVdcProfile`)**: Parses standard ViPER4Android `.vdc` biquad/coefficient text files into 10-band frequency-response magnitudes.
- **6 Built-In Convolver Impulse Presets + `.irs` / `.wav` Import**:
  - Built-in IRS models: Studer Tape, Neumann Concert Hall, Dolby Pro Logic II, BBE Sonic Maximizer, Abbey Road Plate, Harman Studio Reference.
  - `FileImportHelper.importConvolverFile` decodes `16-bit`, `24-bit`, `32-bit` PCM and `32-bit float` mono/stereo/quad WAV/IRS files into a normalized 64-tap stereo FIR kernel + FFT spectral preview, plus `convolverCrossChannelPct` (`0–100%`).

---

## 9. Complete FX Modules & Tone/Spatial/Dynamics Catalog

Implemented in 32-bit float (`PcmDspProcessor`) and mirrored to the HAL (`ViperAudioEngine`):

| Group | Modules & Controls |
|---|---|
| **Clarity & Restoration** | **Spectrum Extension (VSE)** (Strength %), **ViPER Clarity** (`Natural`, `OZone+`, `XHiFi` + dB gain) |
| **Bass & Headphone System** | **ViPER Bass** (`Natural Bass`, `Pure Bass+`, `Subwoofer`, target Hz, dB boost), **Dynamic System** (7 listening devices + Dynamic Bass %) |
| **Analog & Classic Suites** | **Tube Simulator (6N1J)** (even-harmonic saturation), **AnalogX** (Class-A warmth: `Slight`, `Moderate`, `Extreme`), **Classic Enhancers** (`X-Bass`, `X-Wide`, `BBE`, `BBE ViVA`, `Crystalizer`, `AM3D`, `Bongiovi DPS`) |
| **Spatial & Surround** | **Field Surround** (Stereo Width + Mid Image), **Differential Surround** (`1–20 ms` Haas delay), **Headphone Surround+ (VHE)** (`Slight..Level 4`), **3-Band Stereo Imager** (Low / Mid / High width) |
| **Reverb & Modulation** | **Reverberation** (`Dry Studio..Plate Reverb` + Room Size, Sound Field, Damping, Wet, Dry), **7 Modulation FX** (`Flange`, `Invert Flange`, `Slow Chorus`, `Phase Shift`, `Invert Phase Shift`, `Robot 1`, `Robot 2` + Depth/Rate) |
| **Dynamics & Protection** | **Playback Gain Control / AGC** (`Slight..Extreme`, Max Gain X, Max Output dB, Target LUFS), **5-Band Multiband Compressor (MBC)** (`Sub 90 Hz`, `Low 280 Hz`, `Mid 1.2 kHz`, `Hi-Mid 4.5 kHz`, `Air 16 kHz`), **FET Compressor** (Threshold, Ratio, Knee, Attack, Release, Makeup), **Auditory System Protection (Cure Tech+)** (binaural crossfeed + HF fatigue roll-off) |
| **Output & Master Gate** | **Speaker Optimization**, **Loudness Enhancer**, **Output Gain (dB)**, **L/R Channel Pan**, **Master Limiter** (Threshold dB + DC Blocker) |

---

## 10. iQOO 13 Dynamic Light (Monster Halo RGB) Integration

Managed by `IqooDynamicLightController` and **Halo RGB** (`HaloVisualizerScreen`):

### Primary Hardware Strategy: App Notification Beat Mode
On unrooted OriginOS / FuntouchOS (iQOO 13 global `I2401` and CN `V2408A`), the rear **Monster Halo RGB** light is governed by system Dynamic Light policies rather than public third-party LED APIs:

1. **Silent Zero-Ducking Channel**: Creates `NotificationChannel("viperfx_iqoo_halo_beat_pulse", IMPORTANCE_DEFAULT)` with `setSound(null, null)`, `enableVibration(false)`, `setShowBadge(false)`, and `setSilent(true)` so beat pulses **never duck music volume, play chimes, or vibrate**.
2. **Beat-Synchronized Transient Pulses**: Analyzes live Bass (`25–150 Hz`) and beat transients from `HybridAudioPlayer` (or optional system `Visualizer` 512-bin FFT). When energy crosses `beatTriggerThresholdPct` (`30–90%`, default `58%`) outside `beatCooldownMs` (`600–3000 ms`, default `1100 ms`), an asynchronous coroutine cancels `BEAT_NOTIFICATION_ID = 4099`, waits `28 ms`, and posts an auto-expiring (`750 ms` timeout) silent status notification to trigger the iQOO 13 Dynamic Light pulse.
3. **1-Tap Settings Deep-Link**: `openIqooDynamicLightSettings()` tries Vivo/iQOO settings activities (`VivoLightSettingsActivity`, `AmbientLightActivity`, `DynamicEffectsActivity`) with graceful fallback to Display/Settings.

### 3-Step User Setup on iQOO 13
1. Open **System Settings → Dynamic Effects → Dynamic Light → Notifications → Notification Apps** and enable **ViperFX EQ**.
2. Grant Android **Notifications (`POST_NOTIFICATIONS`)** permission inside the **Halo RGB** tab.
3. Tap **Test Notification Beat Pulse** in the app to verify the rear Halo ring flashes on demand without interrupting audio.

### On-Screen 60-FPS Monster Halo Visualizer
- `MonsterHaloVisualizerCanvas` renders a segmented radial Monster Halo ring, inner 32-band circular spectrum, ambient glow, and full-screen mode (`BackHandler` supported).
- **6 Pattern Modes**: `Monster Pulse`, `Spectrum Comet`, `Cyber Wave`, `Bass / Treble Split`, `Fluid Rainbow`, `Beat Strobe`.
- **5 Palettes**: `iQOO Motorsport`, `ViPER Emerald`, `Cyber Neon`, `Tube Amber`, `Aurora RGB`.
- Optional legacy `vivo_light_service` binder/system-service reflection bridge (off by default).

---

## 11. Persistence, File Import & Per-App Profiles

- **DataStore (`viperfx_pro_store`)**: Implemented in `DspRepository.kt` using `Preferences DataStore` + structured `JSONObject`/`JSONArray` serialization:
  - Per-route configs (`route_cfg_v2_HEADSET`, `BLUETOOTH`, `SPEAKER`, `USB_DAC`) with route-tailored defaults (e.g., Speaker Optimization on `SPEAKER`, iQOO TWS DDC on `BLUETOOTH`, Acoustic Studio on `USB_DAC`).
  - Custom Presets (`custom_presets_json`), Custom DDCs (`custom_ddcs_json`), Custom Convolvers (`custom_convolvers_json`), Per-App Profile Rules (`per_app_rules_json`), and Halo RGB Config (`halo_rgb_config_json`).
- **Storage Access Framework (`ActivityResultContracts.OpenDocument`)**: Zero-permission SAF pickers for local audio playback, `.vdc` ViPER-DDC import, and `.irs`/`.wav` Convolver impulse import.
- **Per-App Auto-Profiles**: Matches active external audio sessions (`EXTRA_PACKAGE_NAME`) against user-configured rules (defaulting to Spotify, YouTube, Apple Music, Poweramp, VLC) and switches presets automatically.

---

## 12. Permissions & Google Play Compliance

Declared in `app/src/main/AndroidManifest.xml`:

| Permission | Type | Purpose |
|---|---|---|
| `MODIFY_AUDIO_SETTINGS` | Normal (Install-time) | Attach `AudioEffect` sessions & configure output mix |
| `FOREGROUND_SERVICE` | Normal (Install-time) | Keep non-root DSP & active Halo sync alive in background |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Normal (Install-time) | Android 14+ typed FGS (`foregroundServiceType="mediaPlayback"`) |
| `POST_NOTIFICATIONS` | Runtime (API 33+) | Persistent DSP notification (`4041`) + silent iQOO 13 beat pulses (`4099`) |
| `RECORD_AUDIO` | Runtime (Optional) | Optional Android `Visualizer` FFT capture for external music apps |

**Google Play Policy Alignment**:
- No `READ_EXTERNAL_STORAGE` or `READ_MEDIA_AUDIO` permissions; all file/impulse selection uses Android Storage Access Framework (`OpenDocument`).
- No dynamic code loading, no hidden background recording (in-app Hi-Res playback/synth uses internal PCM analysis with zero `RECORD_AUDIO` prompt needed).

---

## 13. UI, Theming, Typography & Testing

### Visual Design & Layout
- **Studio Obsidian Palette (`Color.kt`, `Theme.kt`)**:
  - Surfaces: `#0B0D10` (`ViperObsidian`), `#12161C` (`ViperRack`), `#1A2029` (`ViperPanel`), `#222A35` (`ViperSlot`)
  - Accents: `#00E676` (`ViperEmerald` — active DSP), `#FFB300` (`ViperAmber` — tube/analog), `#26C6DA` (`ViperCyan` — spatial/FFT), `#FF5252` (`ViperCoral` — peak/warning)
- **Bundled Typography (`Type.kt`, `res/font/`)**: `space_grotesk.ttf`, `inter.ttf`, and `jetbrains_mono.ttf` (used for tabular dB, Hz, ms, LUFS, and bitrate readouts).
- **Adaptive Navigation (`ViperApp.kt`)**: Switches automatically between bottom `NavigationBar` (`< 720.dp`) and side `NavigationRail` (`>= 720.dp`) across 4 primary tabs (`Equalizer`, `FX Rack`, `Halo RGB`, `Profiles`), with `BackHandler` support for secondary tabs and full-screen Halo mode.
- **UI Automation Identifiers**: Interactive buttons, toggles, nav items, and dialogs expose `Modifier.testTag(...)` in `snake_case` (e.g., `master_power_toggle`, `nav_equalizer`, `nav_fx_rack`, `nav_halo_rgb`, `nav_profiles`, `audition_toggle_button`, `save_preset_button`, `flatten_eq_button`).

### Automated Test Suite (`app/src/test/java/com/example/`)
1. **`PcmDspProcessorTest.kt`**:
   - `eqBoostAndCutReflectImmediatelyAtRuntime`: Verifies 62 Hz sine RMS increases (`> 1.8x`) at `+10 dB` and drops (`< 0.55x`) at `-10 dB` immediately at `96 kHz` without toggling `masterEnabled`.
   - `channelPanAndViperBassReflectAccurately`: Verifies full-right `channelPan` attenuation (`> 3.0x` L/R separation), `Subwoofer` ViPER Bass gain at `55 Hz` (`> 1.5x` RMS), and finite clamped (`<= 1.0f`) float outputs.
2. **`ExampleRobolectricTest.kt`**: Runs against Robolectric `@Config(sdk = [36])` verifying application `Context` and `R.string.app_name` (`"ViperFX EQ"`).
3. **`ExampleUnitTest.kt`**: Baseline JVM unit test sanity check.
