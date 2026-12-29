# ViperFX EQ

An equalizer with sound effects for Android 7 and later. It changes the sound of the whole phone, without root.

There are three ways for sound to go through the app:

| | For | What works |
|---|---|---|
| **Other apps** | Everything the phone plays, with Android's own audio effects | Equalizer, headphone corrections, tone effects, compressors and limiter. Surround and reverb only as far as the phone offers them |
| **Built-in player** | Your own audio files | Every effect, calculated by the app in full quality |
| **Capture mode** (experimental, Android 10 and later) | One other app at a time | Every effect. The sound arrives a little later, so it is for music, not for videos. Some apps forbid it |

## Features

- **Equalizer** with 10, 15, 20, 25 or 31 sliders, a dynamic one that turns a band down only while it is loud, and a parametric one with up to 24 filters. The dB you set are the dB you get, however many sliders are up.
- **An honest graph.** It shows the equalizer together with all effects, and by how much the level has to come down so that nothing distorts.
- **Headphone corrections:** import `ParametricEQ.txt` and `GraphicEQ.txt` from [AutoEq](https://github.com/jaakkopasanen/AutoEq), Equalizer APO files and ViPER `.vdc` files, with every filter intact.
- **Effects:** bass, clarity, exciters, tube and amplifier sound, impulse responses (`.irs`, `.wav`), surround, crossfeed, reverb, modulation, automatic gain, compressors, limiter.
- **Presets:** 32 built in, and your own with everything that belongs to them. Compare two sounds at the same loudness, undo and redo.
- **The right sound by itself:** a profile for each kind of output (headset, Bluetooth, speaker, USB and line out), and rules for single apps.
- **Within reach:** notification buttons, a Quick Settings switch, the "Equalizer" entry of music apps, and a start together with the phone.
- **Player** with queue, seeking and lock screen controls.
- **Backup and sharing** as `.viperfx` files, including imported impulse responses.
- Usable with TalkBack, large letters, small phones, landscape and tablets.

## Good to know

- Some phones do not allow one effect for all apps. Then each music app that announces its audio session gets an effect of its own, and apps that do not announce one stay as they are. The System tab shows what your phone does.
- Apps that play directly to the hardware, past Android's mixer, cannot be changed by any equalizer app.
- Android's effect works in blocks. Longer blocks separate the bass better, but add delay. The System tab lets you choose; the default adds about 21 ms.
- The built-in headphone corrections are tuned by ear. For measured ones, import a file from AutoEq.
- The built-in impulse responses are calculated. They are not recordings of studio equipment.

## Privacy

No account, no ads and no internet permission. Your settings stay on the phone and in Android's own backup. The recording permission is only for capture mode; Android asks for it when you turn that on, and nothing is stored.

## Building

You need JDK 21 and the Android SDK (platform 36.1).

```bash
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest    # all tests that run without a phone
```

[build.md](build.md) explains the structure of the code, the signal chain, signing and the tests.

## Licences

The bundled fonts Inter, JetBrains Mono and Space Grotesk are under the SIL Open Font License. Their licence texts are in [`app/src/main/assets/licenses`](app/src/main/assets/licenses) and in the app. No licence has been chosen for the code of this app yet.
