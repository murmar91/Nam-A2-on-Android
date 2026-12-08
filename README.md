# NAM A2 on Android

**English** · [Italiano](README.it.md)

**Your Android phone or tablet becomes a complete rig for guitar and bass.**

Inside you'll find amps and pedals captured with **Neural Amp Modeler (NAM)**, a pedalboard full of effects, a tuner, backing tracks with speed and key control, a multitrack recorder (that also keeps your clean guitar) and videos with the app's direct sound. All you need is a USB audio interface and a pair of headphones.

It's free and open source, with no account, no ads and nobody snooping on what you do. Perfect for playing on headphones at night, working through a slowed-down solo, jotting down an idea on the fly or carrying a pocket-sized rig around.

## Amps and cabs

A NAM model is a real amp or pedal "copied" by a neural network: it sounds and reacts to your playing like the original. You'll find loads of them for free on TONE3000, and you can download them straight from the app.

The app plays A2 models, the new generation, as well as the older ones (A1). An A2 model has a **Lite** version, light on the phone and used by default, and a **Full** version, more faithful but heavier on the phone.

You can use two models at once. If they sit next to each other in the chain, you can connect them in series (the first feeds the second) or in parallel. In parallel, a knob sets how much of each one you hear.

Each model can have its own cab (IR): on the model's page tap **Load IR** and pick a .wav file, or download one from TONE3000. Almost any file works, mono or stereo, at any sample rate: the app converts it. The cab adds no latency, has its own switch and volume, and when you turn it on the level stays roughly where it was.

If an IR is long you can shorten it with the length selector, even while you play. Some files have a flaw you hear as a small echo right after the attack: the app removes it on its own and tells you with "echo removed". The IR is loaded after the model, and the app saves it in the global presets.

## The pedalboard

The effects and the two NAMs are blocks you can put in any order. You move them, remove them and put them back even while you play, without clicks. How to do it is explained further down, in [Usage](#usage).

This is the default order, from guitar to output:

Gate → Pitch → Boost → Comp → Wah → Drive → NAM pedal → **NAM 1** → EQ → **NAM 2** → Pad → Phaser → Chorus → Tremolo → Delay → Reverb → Rotary → IR

Right after installing, though, the app shows only Gate, Boost, Comp, Drive, NAM 1, EQ, Chorus, Delay and Reverb, with only NAM 1 switched on. You add the other blocks from **Board › Setup**.

All the effects were written from scratch for this app.

| Effect | What it does |
|---|---|
| **Gate** | Cuts the hum when you're not playing. With *Auto* the app finds the threshold for you. |
| **Pitch** | Octaves up and down, chords included, a vintage sub-octave for single notes, saturated octaves, or shifts the whole sound by up to two octaves for harmonies. |
| **Boost** | Clean, Treble, Mid or Fat, up to 20 dB. |
| **Compressor** | Simple (Sustain, Level, Blend), Advanced with all the studio controls, or dComp, which behaves like a pedal and has more character. |
| **Wah** | Opens up with how hard you pick, moves by itself, or follows your expression pedal. |
| **Drive** | Overdrive, Distortion, Fuzz, Tube and Tape. The overdrive is transparent: raising the gain adds saturation, but your tone stays your tone. |
| **NAM pedal** | A pedal captured as a "parametric" NAM, with its real knobs. |
| **EQ** | Three bands, or parametric with the curve drawn on screen. |
| **Pad** | Freezes the note you're playing, without the attack, and holds it as a bed under whatever you play next. You can stack up to 8 layers, hold it only while you press, or have every new note freeze by itself. |
| **Phaser** | 4, 6, 8 or 12 stages, stereo. |
| **Chorus** | Stereo chorus, three-voice Ensemble and Vibrato. |
| **Tremolo** | Classic, Harmonic (softer, vintage) and Pan, with seven waveforms and the rate synced to tap tempo. |
| **Delay** | Digital, analog, tape or reverse, with tap tempo and subdivisions. Plus ping-pong, multi-head, shimmer, ducking (the repeats get quieter while you play) and hold (the repeats loop for as long as you like). |
| **Reverb** | Room, Hall, Plate, Spring and Shimmer, where the octaves grow inside the tail. |
| **Rotary** | The Leslie, with Fast, Slow and Brake. Like the real thing, the horn takes about a second to change speed and the drum three or four. |
| **IR** | A free IR you can put anywhere: a second cab, the body of an acoustic guitar or a convolution reverb. |

Delay and reverb have trails: when you switch them off, the repeats fade out instead of stopping dead.

## Presets

There are three kinds of preset. **Global** presets save the whole sound, NAM models included, and they're numbered, so you can also recall them with Program Change messages from a MIDI pedalboard. **Pedalboard** presets save the effects, the NAM levels, series or parallel and the order of the blocks, but leave models, input and master alone. And each effect has its own, from the **Preset** button on its page: they change only the settings, without switching the effect on or off.

Drive and Boost remember the settings of each type. If you tweak the Overdrive, the Fuzz stays the way it was.

## MIDI pedalboards

You can control the app with a Bluetooth pedalboard (M-Vave Chocolate, iRig BlueBoard, AirStep and the like) or a USB one, from **Settings › MIDI controllers**. The search also finds pedalboards already paired with the phone, and the last one you used reconnects by itself when you switch it back on.

With **MIDI learn** you press a footswitch and choose what it should do:

- switch a block on or off
- tap the delay tempo, or loop its repeats (hold)
- change preset or scene
- open the tuner
- move a knob with the expression pedal (volume, mix, drive, wah…)

The app works out by itself what kind of footswitch you're using, and it also works with pedalboards that only send Program Change, like the Chocolate out of the box: in that case you assign the switches one by one. Program Changes you don't assign recall the global presets. If a footswitch doesn't do what you expect, the "Last message" line tells you what arrived and what it did.

With momentary footswitches, each one can do two things: one on a short press, which fires when you let go, and one on a long press, after half a second (adjustable from 0.3 to 1 s). There are also commands that last as long as you hold the switch down, like a pedal that's on only while you press, or the fast Leslie (there's also "Shimmer", but it doesn't work yet).

On stage there's the **Performance view** (Live › Performance). Press the footswitches one at a time and the app learns how your pedalboard is laid out, expression pedal included. Then you give each switch up to three commands (short, long and very long press) and set up as many as 8 modes, which you change by holding a footswitch down for a few seconds. While the page is open, the switches do only what you see in the tiles, which you can also tap with your finger.

## Play-along player

| Feature | Details |
|---|---|
| **Formats** | System decoder (MediaExtractor + MediaCodec): MP3, AAC/M4A, WAV (8/16/24/32-bit, float), FLAC, OGG Vorbis, Opus; ALAC/AMR if the phone supports them. Up to 20 minutes. |
| **Transport** | Play/pause, position slider, jumps of **±1 / 3 / 5 / 10 s** (in portrait the step is selectable, in landscape all eight buttons are shown). A 6 ms fade on jumps and pause: no clicks. |
| **Waveform** | Peaks every 10 ms, computed during decoding; full view or 30 s / 10 s zoom following the playhead; tap = jump, drag = scroll. |
| **A-B loop** | A and B markers (buttons or dragging on the waveform), sample-accurate splice with a **10 ms crossfade**, 0/1/2/4 s pre-roll so you have time to come in. |
| **Key and speed** | **Signalsmith Stretch** (MIT): ±12 semitones plus ±50 cents of fine tuning, speed 50–150% without changing pitch. At neutral settings the stretcher is bypassed. |
| **Mix** | The backing is added to the output after the guitar chain (it doesn't go through amps and effects), with its own volume and meter. |

The track is decoded into RAM (16-bit stereo, ~10 MB per minute) and can play while decoding is still going. If the file's sample rate differs from the engine's (e.g. 44.1 → 48 kHz), a 48-tap sinc interpolator converts it (SNR ~90 dB).

**Measured CPU** (1 x86 core of the test PC, 192-sample blocks): normal playback 0.03% (same rate) / 0.2% (44.1 → 48 kHz); with key or speed changed ~2.4%, much less than an A2-Lite model. The FFT work is spread over several callbacks (`splitComputation`): no spikes that disturb the guitar. After play or a jump with pitch/speed active there's ~90 ms of silence (the stretcher's latency), then the audio starts again exactly from the chosen point.

## Recording (Studio page)

| Feature | Details |
|---|---|
| **What it records** | For each take: the **direct (DI)** guitar and the **processed** one (NAM + effects); in the first take of a session, also the player's **backing**, as you hear it. 32-bit float WAV, written on a separate thread. |
| **Sessions** | A backing plus several takes; later takes are recorded while listening to the session. Volume, mute, solo, rename, delete; timeline with waveforms, tap = jump. |
| **Re-amping** | "Amp" on a take: its clean guitar goes through the current amp and effects; change the sound and listen again. |
| **Latency** | Output + input delay removed from every take; estimated or **measured** with 8 clicks (cable from output to input), ±1 ms fine adjustment. |
| **Export** | Full mix, guitar only, backing only, DI, separate tracks; **24-bit WAV** or **M4A (AAC)**. The chain used is a copy: the live sound doesn't stop. |

The backing's speed and key stay those of the first take (the backing is recorded). YouTube backings can't be recorded. No MP3: the encoders are LGPL.

### Video with the app's audio

| Feature | Details |
|---|---|
| **What it shoots** | The phone camera (CameraX), **without the microphone**: the video's sound is what you hear in your headphones (backing + guitar), recorded by the engine at the same quality as the take. |
| **Options** | Back or front camera, **4K / 1080p / 720p** quality (only those the camera offers), **24 or 30 fps** (24 only if the camera has a fixed 24; music doesn't need 60). The front camera isn't mirrored in the file. |
| **How it works** | Rec starts the camera first and, once it confirms, the audio recording. After Stop, the video goes **without re-encoding** into an MP4 with the session mix (AAC 256 kbit/s): a few seconds of work, and the footage keeps its quality. |
| **Sync** | The two streams are aligned with the monotonic clock (first audio sample ↔ camera start) plus half the output delay; fine adjustment between −500 and +500 ms from the video window, remembered for the phone. |
| **Rotation** | "Rotate 90°" turns the picture by quarter turns (clockwise), both in the preview **before shooting** and in the video window **afterwards**, when you check the sync. The file comes out with the chosen rotation (added to the camera's own). The video isn't re-encoded: only the orientation in the file changes, so there's no quality loss and the video is prepared **only once**, when you press Save to Movies or Share (you can rotate as many times as you like without waiting; the sound isn't redone). The rotation is remembered in the take. |
| **Saving** | Movies/NamA2OnAndroid (it shows up in the Gallery, no storage permission needed) and Share. The take keeps its video: "Video" on the take's card regenerates it with the current mix. |

## Tuner

It opens with the tuning fork in the top bar (next to the power button); while it's open, the output can be muted.
**Chromatic** tuner: one note at a time, for guitar, bass or any instrument.

| Analysis | How it works | Measured accuracy (synthetic strings with inharmonicity, decay and noise) |
|---|---|---|
| **Chromatic** | YIN (de Cheveigné & Kawahara) to recognise the note, then a spectral measurement of the **fundamental** (YIN's periodicity is affected by the harmonics, which on a real string run sharp) | ≤ 0.5 cent from B0 (5-string bass) to E6; open guitar strings ≤ 0.05 cent; a new note in ~0.25 s |

**Scale** indicator (±50 cents, green within ±2 cents) or **strobe** (a wheel that turns in the direction of the error and stops when the note is in tune). A4 adjustable from 415 to 466 Hz.

**CPU** (separate thread, active only while the tuner is open, never in the audio callback): about 1 ms every 40 ms (1 core of the test PC).

> The numbers come from synthetic signals. A real guitar has a sharper attack, body resonances and pickup noise: the final calibration has to be done by playing.

## Technical choices

| Component | Choice | Why |
|---|---|---|
| Audio I/O | **Google Oboe 1.11** (AAudio, exclusive MMAP when available) | Google's official library for low-latency audio; full duplex with non-blocking input reads in the output callback. |
| Neural inference | **NeuralAmpModelerCore v0.6.0** (the official NAM engine, MIT) | It's the reference engine for A2: it loads A2 `.nam` files natively, includes the A2 *fast path* (`NAM_ENABLE_A2_FAST`) with hand-written kernels, and handles Lite/Full from the same file ("slimmable" model). RTNeural doesn't implement the A2 architecture (convolutional head, mixed kernels, slimmable container). |
| Precision | **float32 everywhere** (`NAM_SAMPLE_FLOAT`) | On ARM64 NEON it processes 4 samples per instruction; audio doesn't need double precision. |
| Player pitch/speed | **Signalsmith Stretch 1.4.0** (MIT) | High quality, header-only, already used by Qt Multimedia; Rubber Band (GPL) and SoundTouch (LGPL) ruled out by the licensing policy. |
| Effects | **Own code** (MIT, like the rest of the app) | No obligation to open the source; portable to iOS/macOS. Algorithms from the literature: RBJ filters, Giannoulis-Massberg-Reiss compressor, Dattorro plate, FDN with a Householder matrix, polyphase elliptic half-band filters. |
| UI | Kotlin + Jetpack Compose | Interface drawn in Compose with 2 skins, Classic M and Classic F (Minimal and Night are still in the code but can't be selected, `docs/DECISIONI.md` §7z29), with no XML layouts or extra libraries: knobs, pedals and reliefs are reusable components. The "Palco" typography is the same in every skin (`docs/DECISIONI.md` §7z30): titles and labels in Big Shoulders and Big Shoulders Stencil (page titles), body text in Atkinson Hyperlegible Next; between Classic M and Classic F only the colours change (gold / aluminium titles). Variable fonts in `assets/fonts` (SIL OFL 1.1), downloaded by `scripts/fetch_fonts.sh` (CI does it by itself; if they're missing, the system font is used). Dedicated portrait layout (bottom bar) and landscape layout (side bar, two columns). |
| Build | AGP 9.4 (built-in Kotlin), Gradle 9.6, CMake, prefab | The current configuration recommended by Google. |

### Real-time optimizations
- Audio callback **with no locks, no allocations, no logging**. Parameters via `std::atomic`, read once per block.
- Model loading (JSON parsing, network construction, prewarm) **off the audio thread**; the swap goes through an atomic pointer, and the old model is freed only after the audio thread confirms. Verified with AddressSanitizer and ThreadSanitizer.
- On-the-fly, thread-safe **A2-Lite ↔ A2-Full** switching (handled by NAM Core).
- **Flush-to-zero** of denormals on the audio thread (reverb/delay tails don't slow the CPU down).
- Sample rate: "Auto" follows the interface (48 kHz, the NAM models' rate, if it supports it). Streams always open at the interface's true rate (Android reports it from Android 14): if you choose 44.1 kHz and the interface runs at 48 kHz, the engine runs at 44.1 kHz and converts by itself (`RateConverter`: 32-tap polyphase, ~0.7 ms in total) instead of leaving two conversions to Android and Oboe.
- **ADPF** performance hints enabled (the system raises the CPU frequency based on the callback's load).
- Native code always at `-O3` (Debug builds included), only the `arm64-v8a` and `x86_64` ABIs, 16 KB pages (Android 15+).
- An effect that's switched off uses no CPU; switching on and off fades without clicks.

### Measured load (offline test, 1 x86 core of the build server, 96-sample blocks at 48 kHz)

| Configuration | Load on 1 core |
|---|---|
| All effects on, no NAM | ~2% |
| **All effects + 2× A2-Lite** | ~5% |
| All effects + 2× A2-Full | ~22% |

(Measured with tape delay + multi-head + ping-pong + shimmer, shimmer reverb, ensemble, 12-stage phaser, 4x drive.)

On a phone the numbers are higher (it depends a lot on the SoC). **A2-Lite is the default**; two Full models are realistic only on high-end phones. The real load is shown in the app ("CPU").

## Project structure

```
Nam-A2-on-Android/
├── .github/workflows/android.yml     CI: PC tests and Kotlin logic tests; debug APK only on request
├── scripts/setup_deps.sh             downloads NAM Core v0.6.0 + Eigen + Signalsmith Stretch/Linear
├── scripts/fetch_fonts.sh            downloads the interface fonts (Big Shoulders, Atkinson Hyperlegible Next)
├── docs/                             technical decisions and interface design
├── LICENSE / THIRD_PARTY_NOTICES.md  the project's MIT license and third-party components
├── tests/check_strings.py            checks the texts: same keys and placeholders in English and Italian, arguments of every T.s(...)
├── tests/check_params.py             checks parameters, blocks, stats, player state, tuner and JNI functions Kotlin <-> C++
├── tests/host/                       numerical tests of the engine and player (PC, sanitizers too)
├── gradle/libs.versions.toml         dependency versions
├── build.gradle.kts / settings.gradle.kts / gradle.properties
└── app/
    ├── build.gradle.kts               NDK, CMake, Oboe prefab, Compose
    └── src/main/
        ├── AndroidManifest.xml        RECORD_AUDIO, Bluetooth (MIDI) and INTERNET (TONE3000 window only) permissions, optional features
        ├── java/org/nama2/android/
        │   ├── MainActivity.kt        state, engine, permissions, .nam loading (implements PlayerHost)
        │   ├── tone/ModelDownload.kt  downloading and recognising .nam/.zip from the built-in browser (pure)
        │   ├── ui/Tone3000Dialog.kt   full-screen TONE3000 window
        │   ├── tuner/TunerController.kt chromatic tuner: preferences, readings
        │   ├── rig/                   pedalboard and Easy knobs (pure Kotlin, tested with JUnit)
        │   │   ├── Blocks.kt          blocks, the parameters of each, moves, mono/stereo
        │   │   ├── Rig.kt             per-type memory (Drive/Boost), presets, preset storage
        │   │   ├── Scenes.kt          scenes inside the preset: values, selection, kept tempo, compact format
        │   │   └── MiniJson.kt        minimal JSON for presets and assignments
        │   ├── midi/
        │   │   ├── MidiLogic.kt       MIDI decoding, assignments, long press, MIDI learn (pure Kotlin, tested)
        │   │   ├── BleMidiLogic.kt    Bluetooth device list, log texts, scan limits (pure, tested)
        │   │   ├── Performance.kt     Performance view: pedalboard setup, modes, switches (pure, tested)
        │   │   └── MidiController.kt  MidiManager: USB; Bluetooth LE: scan, verified connection, reconnection
        │   ├── rec/                   recording: sessions and takes (Session.kt, pure and tested), RecordingController, M4aEncoder; video: VideoRecorder (CameraX), VideoMuxer, VideoSync/VideoSettings (pure and tested)
        │   ├── playalong/             play-along player
        │   │   ├── AudioDecoder.kt    decoding (MediaCodec) + waveform peaks
        │   │   └── PlayerController.kt player state and commands (transport, loop, pitch, speed)
        │   ├── ui/                    Compose interface
        │   │   ├── Theme.kt           skin tokens (Classic M and F are selectable) and "Palco" fonts
        │   │   ├── NeuDraw.kt         raised/inset shadows
        │   │   ├── Components.kt      knob, pedal, chip, switch, meter, icons, titles (page, section, card)
        │   │   ├── StableText.kt      texts that change without moving anything: fixed-width digits, reserved space
        │   │   ├── NamApp.kt          shell: top bar, navigation, dialogs
        │   │   ├── RigScreen.kt       Board with Pre / Amp / Post tabs, Setup view (the whole chain), series/parallel
        │   │   ├── BoardWidgets.kt    identical tiles (drawing only), tabs, Output tile
        │   │   ├── DragGrid.kt        pedal grid: tap, double tap, press and hold to move within the section
        │   │   ├── EasyScreen.kt      Live mode: sound, NAM knobs, big pedals, scenes
        │   │   ├── SceneStrip.kt      the preset's scene strip (Live and Setup) and name/colour dialog
        │   │   ├── PerformanceScreen.kt Performance view: switch tiles, modes, setup
        │   │   ├── PresetDialog.kt    preset management (global, pedalboard, single effect)
        │   │   ├── MidiPanel.kt       MIDI controllers: connection, Program Change, assignments
        │   │   ├── MidiDeviceList.kt  controller in use with the arrow, collapsible Bluetooth scan list
        │   │   ├── AmpScreen.kt       NAM models, Lite/Full, drive/volume
        │   │   ├── FxScreens.kt       all the effects (Delay with TAP, Simple/Advanced/dComp Compressor with curve)
        │   │   ├── PlayerScreen.kt    player: waveform, transport, A-B loop, key/speed
        │   │   ├── RecScreen.kt       Rec page: timeline, takes, re-amping, latency, export
        │   │   ├── TunerScreen.kt     chromatic tuner: ±50 cent scale or strobe (TunerStrobe.kt)
        │   │   ├── AudioScreen.kt     Settings page: USB interface, channel, buffer, skin, MIDI, backup
        │   │   └── PlayerHost.kt      UI <-> logic contract
        │   ├── NativeEngine.kt        JNI functions + parameter IDs
        │   ├── AudioDevices.kt        device list (every useful type, USB docks included), sample rate, channels to open
        │   └── audio/                 per-interface memory (StartMemory), silent input (InputCheck), unregistered USB interfaces (UsbAudioCheck): pure Kotlin, tested
        └── cpp/
            ├── CMakeLists.txt
            ├── engine/AudioEngine.*   Oboe full duplex, high-priority callback, automatic buffer, start attempts
            ├── engine/InputBridge.h   input bridge: measured headroom, drift compensation, gaps without clicks, per-channel levels
            ├── engine/RateConverter.h sample-rate conversion (exact polyphase) when the interface runs at a different rate from the engine
            ├── engine/SignalCheck.h   signal check for diagnostics: jumps, invalid values, over 0 dBFS
            ├── engine/LatencyPolicy.h pure rules (Auto buffer, ADPF, order of attempts); MmapPolicy: Android 16 MMAP policy
            ├── engine/EffectChain.*   effect chain (independent of Android)
            ├── engine/NamSlot.*       A2 loading and lock-free swap
            ├── engine/Params.h        parameters shared with Kotlin
            ├── dsp/                   NoiseGate, Compressor, Boost, Drive (+Oversampler), Equalizer,
            │                          Chorus, Phaser, PitchShifter, Octaver + PolyOctave (filter bank for Poly mode),
            │                          Delay, Reverb, Convolver + IrLoader (IR), Rotary (Leslie),
            │                          Pad (spectral freeze) + RealFft
            ├── player/                BackingPlayer (transport, loop, stretch), TrackBuffer, SincResampler
            ├── tuner/Tuner.*          chromatic tuner: lock-free ring buffer, YIN, fundamental in the spectrum
            ├── rec/                   Recorder (lock-free queues + WAV), SessionPlayer (tracks from disk), LatencyProbe, Renderer
            ├── jni/JniBridge.cpp
            └── third_party/           NeuralAmpModelerCore, signalsmith-stretch, signalsmith-linear (downloaded, not in the repo)
```

## Building

### Option A — GitHub Actions (nothing to install)
1. Fork the repository.
2. Pushes and pull requests only run the tests (no APK). For the APK: **Actions › CI › Run workflow**; after the tests it builds
   the debug APK: **Artifacts › NamA2OnAndroid-debug-apk**.
3. Install the APK (signed with the runner's debug key: to update over a previous version you need the same
   key, see *APK signing* below).

### Option B — Android Studio
1. `./scripts/setup_deps.sh` (downloads NAM Core, Eigen and Signalsmith at the pinned versions; if you skip it, CMake downloads them by itself on the first build).
2. Open the folder in Android Studio (a recent version that supports AGP 9.4) and press Run. The SDK installs the NDK and CMake automatically.

From the command line: `./gradlew assembleRelease` → `app/build/outputs/apk/release/`.

### Engine tests on PC
```
./scripts/setup_deps.sh
cmake -S tests/host -B build-host && cmake --build build-host -j
./build-host/dsp_tests app/src/main/cpp/third_party/NeuralAmpModelerCore/example_models/A2.nam
./build-host/player_tests
./build-host/tuner_tests
./build-host/ir_tests
./build-host/utf_tests
./build-host/bridge_tests
./build-host/engine_tests
```
`bridge_tests` exercises the input bridge with simulated interfaces (MMAP 48 kHz, 44.1 kHz with 96/89 blocks, shared 96/192 with jitter, drift up to ±1000 ppm with and without timestamps, wrong timestamps, 10 ms blocks, input and output stalls, 4 channels, silence; `BRIDGE_SEED=n` changes the cases), the sample-rate converter (accuracy, aliasing, blocks of every size) and the signal check (jumps, invalid values). `engine_tests` runs the real engine with a simulated interface in place of Oboe/AAudio: order and memory of the start attempts, exclusive mode that fails, automatic buffer with xruns, "Minimum latency" with the engine running, channels, silence, interface unplugged, 44.1 kHz with the interface stuck at 48 kHz (also with drift) and input and output at different rates, signal checks at the four points of the path (it needs the Oboe source, downloaded by `setup_deps.sh`).
`ir_tests` checks partitioned convolution against direct convolution (lengths from 1 to 9000 taps, random block sizes, in place, after reset), the exact delay, WAV reading (PCM 8/16/24/32, float 32/64, extensible, truncated file), resampling (sine, anti-alias), preparation (initial silence, trimming with a fade, unit energy) and the cost. `utf_tests` checks the JNI bridge's text conversions (standard UTF-8 and Modified UTF-8 ↔ UTF-16: emoji, null, invalid bytes).
`tuner_tests` (synthetic strings: inharmonic partials, pluck, decay, noise; `TUNER_SEED=n` changes the random cases) checks: chromatic from B0 to E6 at 44.1/48/96 kHz, silence and noise, holding the reading, note changes, diagnostic logging; zero allocations on the audio thread, audio/analysis/UI concurrency, CPU.
`pnam_tests` (parametric NAMs) uses third-party parametric models that aren't in the repository: see the header of `tests/host/pnam_tests.cpp`.
`player_tests` checks: bit-exact copy at the same rate, resampler quality (SNR ~90 dB, aliasing < −80 dB from 96 kHz), jumps/pause without clicks, exact A-B loop period and a continuous splice, ±12 semitone pitch, 0.75x speed without a pitch change, alignment after a jump, end of track, playback during decoding, **zero allocations on the audio thread**, swapping the track with the audio thread running, CPU.

`dsp_tests` checks, among other things: default order bit-identical to the previous fixed chain, NAMs in series/parallel with blend (linear test models), non-adjacent NAMs always in series, reordering while playing without clicks, 60 random orders, compressor curve (error < 0.6 dB), attack, drive aliasing reduction, exact echo/multi-head/ping-pong timing, shimmer pitch, Shimmer pitch shifter without grain-rate wobble and at constant power, Swell, octaves growing in the tail, stability of delays and reverbs at extreme settings (30 s), levels matched across reverb types, 400 random parameter combinations, trails after switching off, phaser rate identical with blocks of every size, CPU load of the full chain.

Kotlin logic (pedalboard, per-type memory, presets, MIDI): `./gradlew testDebugUnitTest` (also in CI).

> If Gradle can't find `com.google.oboe:oboe:1.11.0`, set `oboe = "1.10.0"` in `gradle/libs.versions.toml`: the API used is the same.

## Usage
1. Connect the USB audio interface with an OTG adapter (preferably a powered one), guitar into any input: in **Settings › Guitar channel** you choose between IN1…IN8, and a meter for each channel shows where the signal arrives. If you plug the interface in with the audio already on, the app switches to it by itself.
2. Grant the **Record audio** permission: Android treats the USB input as a microphone. The audio isn't saved.
3. Choose input/output (the USB interface is selected automatically) and press **Start**.
4. Load a `.nam` file with **Load .nam**, or tap **TONE3000**: the site opens full screen; find a profile and tap *Download* (a `.zip` works too: if it contains several models, or models and IRs, the **whole folder** goes into the Library under the profile's name and the first model is loaded into the slot) and the file goes straight into NAM 1 or NAM 2. Choose **A2-Lite** or **A2-Full**.
5. The **Board** has three tabs: **Pre** (before the NAMs), **Amp** (the two NAMs and the series/parallel connection), **Post** (after the NAMs, plus the **Output** level), with identical tiles in two columns. Tap = on/off, double tap = controls, press and hold = the tile lifts and you move it within its tab (this changes the order of the chain). **Setup** shows the whole chain: tap = remove or put back a block, press, hold and drag = move it, even to another tab (the tabs follow the position of the NAMs); the NAMs are highlighted. At the top is the global preset: ◀ ▶ to browse them, *Preset* to save them. Knobs are adjusted by dragging vertically; double tap = default value. Adjust the gate until the hum at rest goes away, then the model's drive/volume and the effects.
6. **Tap tempo** (Effects › Delay): tap TAP at least twice in time; the delay follows the chosen subdivision. Moving the time knob by hand goes back to "free time".
7. **Backing tracks**: in **Studio** tap **Load › Audio track**, then ▶. Jump with ±N s (1/3/5/10 s steps), tap the waveform to move around. Press **A** and **B** while listening to create the loop (it turns on by itself), drag the markers on the waveform to fine-tune them, *Go to A* starts again with the chosen pre-roll. Knobs: Key (semitones), Tuning (cents, for songs not tuned to 440 Hz), Speed, Backing volume. Double tap = default value.
8. **Tuner**: tap the tuning fork at the top and play one string at a time: the dot moves to the centre (green = within ±2 cents); with the strobe, the wheel stops when the note is in tune. "Mute the output" silences guitar and backing while you tune.
9. **Audio problems** (won't start, freezes, the interface stops responding): **Settings › Diagnostics › Save diagnostic report** and attach the file. If the engine doesn't respond for 12 s, a window appears showing exactly where it got stuck.
10. **Live / Setup mode** (button under the title, or **Settings › Mode**): Live shows the sound selection (the global presets, ◀ ▶), three knobs for each NAM, the big pedals (tap = on/off, double tap = edit, press and hold = move within its Pre / Amp / Post section) and the scenes; at the bottom Rig, Scene, Performance, Tuner, Studio, Settings. **Editor** adds and deletes pedals and scenes and saves the preset (snapshots are gone: a preset is the whole sound). **Scenes inside the preset** (up to 8): each scene is a complete sound, that is every knob and every pedal on or off; NAM models, IRs and pedal order belong to the preset, so changing scene doesn't reload anything. Changes apply to the scene you're hearing, or to all of them with "All scenes"; the tapped tempo stays when you change scene; the preset opens on the first scene. The scene strip is also on the Rig page and in the Setup view (tap on the active scene = name, colour, delete; + = copy of the scene you're hearing). **Classic M / Classic F** skin in **Settings › Appearance** (a fresh install starts with **Classic M**; anyone who used Minimal or Night, no longer selectable, moves to Classic M). When you rotate the phone, the interface switches to the landscape layout without stopping the audio.
11. **Backing from YouTube**: **Studio › Load › YouTube**, paste the link (or "Paste from clipboard"). The official player is used: play, jumps, speed, volume and the A-B loop remain; key and waveform don't (YouTube doesn't allow processing its audio). "Tracks" goes back to local files.
12. **Recording**: in **Studio** press **Record** (guitar and, if a track is loaded, the backing). In a new session the first take also records the backing; in a session that already has tracks, the new take goes on top of them, from the playhead position. "Amp" on a take runs it through the current amp and effects. **Measure** (Latency compensation), with a cable from the headphone output to the interface input, makes takes sample-accurate. **Export…** saves WAV or M4A wherever you like. **Video** (in Studio): turn on the switch, grant the camera permission, choose camera, quality and fps and check the framing in the preview (if it's rotated, **Rotate 90°**); the recording also captures the picture. After Stop tap **Watch**: the video already has the app's sound; if the sound seems early or late, adjust the sync with − / + (once per phone); if the picture isn't upright, press **Rotate 90°** as many times as needed, then **Save to Movies**.
13. The output **Buffer** is **Auto**: it starts low and goes up by one burst by itself if crackles (xruns) appear, then remembers it for that interface. You can fix it at 1–4 bursts. If **CPU** goes above 80%, switch to A2-Lite or use fewer effects.

**Minimum latency** (Settings page, next to the buffer): a 1-burst buffer and zero input headroom; both go up by themselves, in small steps, if crackles or gaps appear. It also works on phones without an exclusive path (there the latency stays higher, but the sound doesn't break up).

**Input and drift.** Between input and output there's a bridge (`engine/InputBridge.h`) that measures at start-up how much headroom those blocks really need, compensates the drift between the clocks (measured from the timestamps of the two streams, a few ppm) with inaudible speed corrections, and fades over gaps instead of clicking. Without drift the samples pass through unchanged. On the Settings page, under "Engine": path (exclusive/shared, MMAP), estimated latency, input headroom, drift and gaps; the diagnostic report includes all of it, connected USB interfaces too.

**44.1 kHz.** Many USB interfaces on recent phones stay at 48 kHz even if you ask for 44.1 (Galaxy S24 with a Zoom H4n or a Tascam US-20x20): Android would convert the output and Oboe the input, and the sound crackles. The app opens the interface at its true rate and converts by itself (~0.7 ms more); under "Engine" you'll see "Interface at 48000 Hz: the app converts to 44100 Hz". If an Android conversion remains, "Android is converting" tells you.

**Per-interface memory.** For each input/output pair the app remembers the start mode that works and the buffer and headroom it needs: next time it starts right away with the right settings (this resets after an app or Android update).

**If the input is silent**, the app tells you why: Android muting the app (another app is using the microphone, microphone access is off), signal on another channel, an interface that sends only silence, no data. **If the interface doesn't show up**: it's connected over USB but Android doesn't offer it as an audio interface (power, "class compliant" mode, "Disable USB audio routing" in Developer options): the app recognises this from the USB descriptors and tells you.

Tips: headphones or monitors connected to the interface (not Bluetooth: 150–300 ms of latency); "exclusive (MMAP)" mode shown at the top = lowest-latency path.

## Input meter and guided setup
The **IN** meter (at the top of the Settings page) changes colour: dim bar = too low, normal = right, orange = high, red = clipping. A tick marks the highest peak (1.5 s) and an LED stays lit for 2 s after a clip. **Tapping the meter** starts the guided procedure: you play hard for 5 seconds, the app measures the peak and offers "Apply (±N dB)" on the input gain (target: −12 dB peak). The peak is measured after the input gain: if the interface clips before that, the app can't see it and tells you.

## Backup
On the **Settings** page, **Backup** card: **Export** saves a `.zip` file (wherever you choose) with settings, effect values, presets (global, pedalboard, effect), chain order, MIDI map, tuner, **Library models and IRs with folders and categories**. **Restore…** reads a backup file: **Merge** adds files and presets without touching yours (with the same id, yours wins); **Replace** also uses the backup's settings and presets. It never deletes Library files. After restoring, the app closes: open it again.

Deliberately left out: **recorded sessions**, the chosen audio interface, Bluetooth devices and measured latencies (tied to this phone). The format is documented in the `README.txt` inside the zip (settings by name, JSON presets, original `.nam`/`.wav` files), designed to be readable from another platform too. Third-party models (for example from TONE3000) end up in your backup as files: keep them to yourself and respect their license.

## Model and IR library
Every `.nam` model and every `.wav` IR you load (from a file or from TONE3000) is copied into the app's storage, in the "Library" (buttons on the Amp page): presets always find them and you can reload them from there without hunting for the file.

**Folders and categories.** A download with several files (a TONE3000 zip) becomes a folder named after the profile: it opens and closes in the list and can be deleted in one go. Each file or folder can have a **category** (Guitar, Bass, Other; more than one if needed) and the Library can be filtered by category. The category comes from the **tags on the TONE3000 page** at download time; it's never guessed from the name (a "Bassman" is a guitar amp). Without tags it stays "No category" and you assign it by hand with the 🏷 button.

**Readable list.** The Library opens full screen. Names are shown clean (without `.nam`/`.wav` and without underscores), inside folders the part at the start shared by every file is dropped, there's **search** (ignoring case and accents, all words) and the category filters wrap instead of being cut off. The file in use is marked with ●; a folder can be **renamed** (✎) and the presets that use it keep working. The file names don't change: it's only how they're displayed. Tapping a sound loads it **without closing the Library**, so you can try one after another; to go back home press Back (or ✕).

## IR pedal
A pedalboard block with a **free IR** (`.wav` file, up to 2 s) that you can place anywhere in the chain. Right after the model it's a cab or the body of an acoustic instrument (**Mix 100%**); at the end of the chain it's a **convolution reverb** (**Mix 20–40%**). It has a switch, **Mix** (original ↔ IR), **Level** (−24…+12 dB) and the same length selector as the models' IRs. The signal stays mono or stereo as it is; if it's stereo, both channels go through the same IR. The IR is remembered and is part of the global presets; session export uses it. With the pedal off it costs no CPU. Limits: the IR is mono (a stereo file is reduced to mono), so the output of a convolution reverb is mono if the signal was mono.

## Privacy
No data leaves the phone unless you send it (a diagnostic report you share, a take you share). No account, ads, usage statistics or crash-reporting services; the network is used only by the TONE3000 window and the YouTube player, both opened by you.

## Languages
The interface is in **English** (base language) and **Italian**. The texts are in `app/src/main/res/values/strings.xml` and `values-it/strings.xml`, and in the code they're read with `T.s(R.string.key, arguments…)`. To add a language: a `values-xx/strings.xml` folder with the same keys and a line in `res/xml/locales_config.xml`. `python3 tests/check_strings.py` (also in CI) checks keys, placeholders and arguments. The diagnostic report stays in Italian. Details in `docs/DECISIONI.md` §7g.

## If the USB interface won't start

Sometimes Android's audio service freezes while opening a USB interface (seen with the H4): apps can't fix it and usually the phone has to be restarted. The app recognises this, tries once more, then explains it (unplug the interface, restart, plug it back in) and doesn't silently fall back to the phone's microphone. The diagnostic report includes the reason for the previous exit and the log saved at the first failure.

## Roadmap
- Foreground service to play with the screen off.
- Tuner: calibration on real guitar and bass recordings.
- Player: saved loops for each track, playlists, count-in.
- Rec: punch-in (replacing part of a take), metronome, speed/key applied to takes too.
- Video: recording with the screen off (camera-type foreground service), optional HEVC, tap to focus.
- Input level calibration (dBu) using the level metadata included in A2 files.
- Dedicated resampling for devices that don't support 48 kHz.
- **iOS / macOS**: `EffectChain`, `NamSlot` and `dsp/` are portable C++ with no Android dependencies. All it takes is replacing `AudioEngine` with a Core Audio render callback (`AVAudioEngine` / AudioUnit) and writing the UI in SwiftUI; alternatively, Compose Multiplatform to share the interface too.

## Documentation

These documents are in Italian.

- [`docs/DECISIONI.md`](docs/DECISIONI.md): technical choices and licenses, and the reasons behind them
- [`docs/ANALISI.md`](docs/ANALISI.md): project analysis, issues and proposals
- [`docs/COMPATIBILITA-USB.md`](docs/COMPATIBILITA-USB.md): interfaces, phones and USB driver tests
- [`docs/design/`](docs/design/) and [`docs/tutorial/`](docs/tutorial/): interface design and step-by-step tutorials

## License
The app's code is released under the **MIT** license: see [`LICENSE`](LICENSE). Third-party files and libraries
remain under their own licenses: list and texts in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Third-party licenses
NeuralAmpModelerCore — MIT (includes the stock `A2.nam` model, MIT, in `app/src/main/assets/factory/`) · Eigen — MPL 2.0 · Oboe — Apache 2.0 · Signalsmith Stretch and Signalsmith Linear — MIT · NeuralAudio (parametric NAMs) — MIT, with math_approx — BSD 3-Clause · Big Shoulders, Big Shoulders Stencil and Atkinson Hyperlegible Next — SIL Open Font License 1.1 (downloaded with their licenses into `app/src/main/assets/fonts/`). The effects are the project's own original code (the half-band coefficients are computed with the public Valenzuela–Constantinides algorithm, the same one used by HIIR, WTFPL).

## APK signing

There's no key in the repository. Without any configuration, builds are signed with the debug key. To sign with your own
key (so every new build installs over the previous one, without losing presets and settings), set
`NAM_KEYSTORE_FILE`, `NAM_KEYSTORE_PASSWORD`, `NAM_KEY_ALIAS` and `NAM_KEY_PASSWORD` as environment variables or in your
`~/.gradle/gradle.properties`. Keep the keystore out of the repository (`*.jks` and `*.keystore` are in `.gitignore`).
The `versionCode` follows the CI run number.
