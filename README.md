# NAM A2 on Android

**English** · [Italiano](README.it.md)

**Turn your Android phone or tablet into a complete guitar and bass rig.**

It brings together amps and pedals captured with **Neural Amp Modeler (NAM)**, a full pedalboard of effects, a tuner, backing tracks with speed and key control, a multitrack recorder (which also keeps your clean DI signal) and video recording with the app's own audio. All you need is a USB audio interface and a pair of headphones.

It's free and open source: no account, no ads, no tracking. Perfect for late-night practice on headphones, slowing down a solo to learn it, capturing an idea before it slips away, or carrying a rig in your pocket.

**Download:** [latest release (APK)](https://github.com/murmar91/Nam-A2-on-Android/releases/latest) · Android 10 or later

<p align="center">
  <img src="docs/screenshots/board.jpg" width="300" alt="Board page: the pedalboard's 18 blocks, presets and scenes">
  &nbsp;&nbsp;
  <img src="docs/screenshots/live.jpg" width="300" alt="Live mode: NAM model knobs and big pedals">
</p>
<p align="center"><em>Board: block-based pedalboard, presets and scenes · Live: NAM knobs and big pedals for playing</em></p>

## Amps and cabs

A NAM model is a real amp or pedal captured by a neural network: it sounds and responds to your playing just like the original. Thousands are available for free on TONE3000, and you can download them directly from the app.

The app runs the new-generation A2 models as well as the earlier A1 ones. Every A2 model comes in two versions: **Lite**, which is lighter on the CPU and used by default, and **Full**, which is more accurate but more demanding.

You can run two models at once. When they sit next to each other in the chain, you can connect them in series (the first feeds the second) or in parallel, with a knob that blends between the two.

Each model can have its own cab (IR): on the model's page tap **Load IR** and choose a .wav file, or download one from TONE3000. Almost any file works, mono or stereo, at any sample rate: the app converts it for you. The cab adds no latency, has its own on/off switch and level, and switching it on keeps the volume roughly where it was.

Long IRs can be shortened with the length selector, even while you play. Some files have a defect that sounds like a faint echo right after the attack: the app removes it automatically and shows "echo removed". Load the model first, then the IR; the IR is saved in the global presets.

The app comes with the **mattfig pack**: 32 free NAM A2 profiles by [mattfig](https://www.mattfig.com) and 30 ready-made
global presets, added to the Library at startup without touching yours (see [third-party notices](THIRD_PARTY_NOTICES.md)).

## The pedalboard

The effects and the two NAMs are blocks you can arrange in any order. You can move, remove and restore them while you play, without clicks. See [Usage](#usage) below for how.

This is the default order, from guitar to output:

Gate → Pitch → Boost → Comp → Wah → Drive → NAM pedal → **NAM 1** → EQ → **NAM 2** → Pad → Phaser → Chorus → Tremolo → Delay → Reverb → Rotary → IR

On a fresh install, though, the chain contains only Gate, Boost, Comp, Drive, NAM 1, EQ, Chorus, Delay and Reverb, and only NAM 1 is switched on. You can add the other blocks from **Board › Setup**.

All the effects were written from scratch for this app.

| Effect | What it does |
|---|---|
| **Gate** | Silences hum and noise when you're not playing. In *Auto* mode the app sets the threshold for you. |
| **Pitch** | Octaves up and down that track chords too, a vintage sub-octave for single notes, saturated octaves, or a shift of the whole signal by up to two octaves for harmonies. |
| **Boost** | Clean, Treble, Mid or Fat, up to 20 dB. |
| **Compressor** | Simple (Sustain, Level, Blend), Advanced with all the studio controls, or dComp, which behaves like a pedal and has more character. |
| **Wah** | Responds to your picking dynamics (envelope), sweeps on its own, or follows your expression pedal. |
| **Drive** | Overdrive, Distortion, Fuzz, Tube and Tape. The overdrive is transparent: turning up the gain adds saturation while keeping your own tone. |
| **NAM pedal** | A pedal captured as a "parametric" NAM model, with its original knobs. |
| **EQ** | Three-band, or parametric with the curve shown on screen. |
| **Pad** | Holds the note you’re playing, minus its attack, and sustains it as a backdrop under whatever you play next. You can stack up to 8 layers, sustain it only while the switch is held, or have every new note freeze automatically. |
| **Phaser** | 4, 6, 8 or 12 stages, stereo. |
| **Chorus** | Stereo chorus, three-voice Ensemble, and Vibrato. |
| **Tremolo** | Classic, Harmonic (smoother, vintage) and Pan, with seven waveforms and the rate synced to tap tempo. |
| **Delay** | Digital, analog, tape or reverse, with tap tempo and subdivisions. Plus ping-pong, multi-head, shimmer, ducking (the repeats duck while you play) and hold (the repeats loop for as long as you like). |
| **Reverb** | Room, Hall, Plate, Spring and Shimmer, where octaves gradually bloom inside the tail. |
| **Rotary** | A Leslie speaker, with Fast, Slow and Brake. As on the real thing, the horn takes about a second to change speed and the drum three to four seconds. |
| **IR** | A standalone IR you can place anywhere: a second cab, the body of an acoustic guitar, or a convolution reverb. |

Delay and reverb have spillover: when you switch them off, the tails fade out naturally instead of cutting off.

## Presets

There are two kinds of presets. **Global presets** store the entire sound, NAM models included. Their page opens full screen and shows every name in full: tap = load, press, hold and drag = move, **⋮** = rename or delete; **Save new** and **Update active** are at the bottom. The number next to the name is the MIDI Program Change that recalls the preset. Each effect also has its own presets, from the **Preset** button on its page: they change only the settings, without switching the effect on or off.

Drive and Boost remember separate settings for each type: if you tweak the Overdrive, the Fuzz stays exactly as it was.

## MIDI foot controllers

You can control the app with a Bluetooth MIDI foot controller (M-Vave Chocolate, iRig BlueBoard, AirStep and similar) or a USB one, from **Settings › MIDI controllers**. A controller plugged into the **5-pin MIDI IN of your audio interface** works too when the interface uses the app's USB driver: the app reads that port itself, because Android loses it together with the audio. The scan also finds controllers already paired with the phone, and the last one you used reconnects automatically when you switch it back on.

With **MIDI learn** you press a footswitch and choose what it does:

- switch a block on or off
- tap the delay tempo, or hold its repeats in a loop
- change preset or scene
- open the tuner
- move a knob with the expression pedal (volume, mix, drive, wah…)

The app detects on its own what kind of footswitch you're using, and it also works with controllers that only send Program Change, such as the Chocolate in its factory mode: in that case you assign the switches one at a time. Unassigned Program Changes recall the global presets. If a footswitch doesn't do what you expect, the "Last message" line shows what was received and what it triggered.

Momentary footswitches can do two things each: one on a short press, which fires on release, and one on a long press, after half a second (adjustable from 0.3 to 1 s). There are also commands that stay active only while you hold the switch down, such as a pedal that is on only while pressed, or the fast Leslie speed ("Shimmer" is listed too, but doesn't work yet).

For the stage there's the **Performance view** (Live › Performance). Press the footswitches one at a time and the app learns your controller's layout, expression pedal included. You can then give each switch up to three commands (short, long and very long press) and set up to 8 modes, which you switch between by holding a footswitch for a few seconds. While this page is open, the switches do only what the on-screen tiles show, and you can also tap the tiles with your finger.

## Play-along player

| Feature | Details |
|---|---|
| **Formats** | System decoder (MediaExtractor + MediaCodec): MP3, AAC/M4A, WAV (8/16/24/32-bit, float), FLAC, OGG Vorbis, Opus; ALAC/AMR if the phone supports them. Up to 20 minutes. |
| **Transport** | Play/pause, position slider, skips of **5 s** with − and + (with Snap on, from line to line of the grid). A 6 ms fade on skips and pause: no clicks. |
| **Waveform** | Peak and RMS every 10 ms, computed during decoding. The scale is worked out first over the whole track (typical level of the loud and of the quiet parts): loud parts reach 75% of the height, so a loudly mastered track no longer looks like a flat, clipped block, and a quiet recording still shows. Zoomed out you see the RMS (the shape of the song), zoomed in the peaks too; once the tempo is known, numbered bar lines and beat lines. Below: elapsed time, bar and beat, time left. Tap = go there; drag = scroll the view (whole-track view: move the playhead); hold = «Set A / Set B / Go here / Bar starts here»; the A and B markers and the playhead are dragged by their handles. Zoom with two fingers on the point you look at, or with the − / + buttons (down to 1 s); **All**; the view stays where you put it until you tap **Follow**. |
| **Track tempo and key** | Analysed automatically every time a track opens, while it decodes: **BPM** and beats (onset autocorrelation and Ellis' dynamic-programming beat tracker, with a half/double check), first beat of the bar (kick and chord changes), **key** (chromagram with Krumhansl and Temperley profiles) and the track's **tuning** against A = 440. Manual fixes: tempo ×½ / ×2, 3 or 4 beats per bar, «Bar starts here». |
| **Tempo · Key · Loop tabs** | Below the transport, three tabs that show their value (131 BPM, Am, A–B). **Tempo**: −/+ by 1 BPM (hold to repeat), 50–150% slider, «Original». **Key**: ♭/♯ by a semitone showing the resulting key (A minor → G minor), ♭/♯ by a cent, **Tune to 440** compensating the detected tuning. **Loop**: A, ✕, B, on/off; length 1/2/4/8/16 bars; move by its own length; ±50 ms nudges; **Snap** to the grid in the loop bar (Off, 1/1 = the bar, 1/2, 1/4, 1/8, 1/16: the playhead, A and B stop only on the grid lines, − and + jump from line to line); pre-roll 0/1/2/4 s or **1 bar**. Backing volume below the tabs. |
| **A-B loop** | Sample-accurate looping with a **10 ms crossfade**. **Saved loops** per song (suggested name «Bars 9–12»): tap = recall; menu to rename, take the current A–B, delete. **Speed trainer**: from 50–90% up to 80–120%, +1/2/5/10% every 1–4 loop passes (counted by the engine). |
| **Per-song memory** | Transposition, fine tuning, speed, tempo fixes and saved loops stay with the song (file name and length) and come back next time it opens. |
| **Key and speed** | **Signalsmith Stretch** (MIT): ±12 semitones plus ±50 cents of fine tuning, speed 50–150% without changing pitch. At neutral settings the stretcher is bypassed entirely. |
| **Mix** | The backing track is mixed into the output after the guitar chain (it doesn't go through the amps and effects), with its own volume and meter. |

The track is decoded into RAM (16-bit stereo, ~10 MB per minute) and can start playing while decoding is still in progress. If the file's sample rate differs from the engine's (e.g. 44.1 → 48 kHz), a 48-tap sinc interpolator converts it (SNR ~90 dB).

**Measured CPU** (1 x86 core of the test PC, 192-sample blocks): normal playback 0.03% (same rate) / 0.2% (44.1 → 48 kHz); with key or speed changed ~2.4%, far less than an A2-Lite model. The FFT work is spread over several callbacks (`splitComputation`): no spikes that could disturb the guitar. After play or a skip with key/speed active there's ~90 ms of silence (the stretcher's latency), then playback resumes exactly from the chosen point.

## Recording (Studio page)

| Feature | Details |
|---|---|
| **What it records** | For each take: the **direct (DI)** guitar and the **processed** guitar (NAM + effects); in the first take of a session, the player's **backing track** too, exactly as you hear it. 32-bit float WAV, written on a separate thread. |
| **Sessions** | One backing track plus multiple takes; each new take is recorded while you listen to the session. Volume, mute, solo, rename, delete; timeline with waveforms, tap = seek. |
| **Loop and overdub** | The A-B loop also works on a recorded session (backing and takes), with the same Loop tab and markers you drag on the track timeline; bars come from the song or from analysing the recorded backing. With the loop on, **Rec** records **one pass** (then the loop carries on with your take in it) or, with **Continuous overdub**, one pass after another: each pass becomes a layer you hear from the next pass, like a groove-box sequencer. Passes where you don't play are not kept; **Remove last layer** works during the overdub too. Starting from a loop on the Player's track, the first pass also records the backing and the session takes over without a gap. Up to 24 tracks. In Studio the waveform, the loop bar (A and B corner markers, on/off, ‹‹ ››, 1–16 bars, One pass / Overdub, Snap) and Play/Rec stay fixed at the top; everything else scrolls below. |
| **Metronome** | Below the track's tabs or the session loop: tempo 30–300 BPM (repeating − / +, **Tap**, slider), 2–7 beats per bar, click, wood or hi-hat sound, volume and an accent on the first beat. While the track or the session plays, the click lands on their beats (also slowed down and in the loop); you can also keep it at its own tempo. Without a track, **Loop on the metronome** starts Rec with one bar of count-in and a 1–16 bar loop (one pass or continuous overdub). Recording without a track with the click on keeps the click's beats in the session. The click is never recorded. |
| **Loop station** | A foot-controlled looper over any page: MIDI key **LOOP** (opens it; then tap = stop, double tap = clear, hold = exit) and a **REC/PLAY** switch chosen on the page (by default the first on the pedalboard, the second if the first is LOOP) that, while the loop station is open, only does REC/PLAY (record → play → overdub; hold 1 s = delete the last overdub), plus an optional **STOP** switch (tap = stop, hold = clear). The **1-switch looper** (MIDI learn) does it all with one key without opening the page, with the same settings: tap = rec / play / overdub, double tap = stop, hold = delete the last overdub (when stopped, the loop); the other keys keep their functions. First pass free, timed on the MIDI messages' arrival, or on the **metronome** (optional count-in bar, ends on the nearest bar). The press after the first pass does **Overdub**, **One pass** or **Replace** (saved choice); holding LOOP stops the loop or lets it play. The loop lives in memory (up to 3 minutes), plays over the guitar while you change presets and scenes, and can be saved as a Studio session. |
| **Re-amping** | "Amp" on a take sends its clean guitar through the current amp and effects: change the sound and listen again without replaying. |
| **Latency** | Output + input delay is compensated in every take: estimated, or **measured** with 8 clicks (loopback cable from output to input), with ±1 ms fine adjustment. |
| **Export** | Full mix, guitar only, backing only, DI, separate tracks; **24-bit WAV** or **M4A (AAC)**. Export uses a copy of the chain, so the live sound keeps playing. |

The backing track keeps the speed and key of the first take, since the backing itself is recorded. Tracks opened through the Player (YouTube ones included) are recorded like any file. No MP3 export: the available encoders are LGPL.

### Video with the app's audio

| Feature | Details |
|---|---|
| **What it records** | The phone's camera (CameraX), **without the microphone**: the video's soundtrack is what you hear in your headphones (backing + guitar), recorded by the engine at the same quality as the take. |
| **Options** | Rear or front camera, **4K / 1080p / 720p** (only the resolutions the camera supports), **24 or 30 fps** (24 only if the camera offers a fixed 24 fps; music videos don't need 60). Front-camera footage isn't mirrored in the file. |
| **How it works** | Rec starts the camera first and, once the camera confirms, the audio recording. After Stop, the video is muxed **without re-encoding** into an MP4 with the session mix (AAC 256 kbit/s): it takes a few seconds and the footage keeps its full quality. |
| **Sync** | The two streams are aligned using the monotonic clock (first audio sample ↔ camera start) plus half the output delay; fine adjustment from −500 to +500 ms in the video window, remembered per phone. |
| **Rotation** | "Rotate 90°" rotates the picture clockwise in quarter turns, both in the preview **before recording** and in the video window **afterwards**, when you check the sync. The file is saved with the chosen rotation (on top of the camera's own). The video isn't re-encoded: only the orientation flag in the file changes, so there's no quality loss and the video is prepared **only once**, when you press Save to Movies or Share (you can rotate as often as you like without waiting, and the audio isn't re-rendered). The rotation is saved with the take. |
| **Saving** | Movies/NamA2OnAndroid (it appears in the Gallery, no storage permission needed) and Share. The take keeps its video: "Video" on the take's card regenerates it with the current mix. |

## Tuner

Open it with the tuning-fork icon in the top bar (next to the power button); while it's open, the output can be muted.
It's a **chromatic** tuner: one note at a time, for guitar, bass or any other instrument.

| Analysis | How it works | Measured accuracy (synthetic strings with inharmonicity, decay and noise) |
|---|---|---|
| **Chromatic** | YIN (de Cheveigné & Kawahara) to detect the note, then a spectral measurement of the **fundamental** (YIN's period estimate is skewed by the harmonics, which run sharp on a real string) | ≤ 0.5 cent from B0 (5-string bass) to E6; open guitar strings ≤ 0.05 cent; a new note is read in ~0.25 s |

**Meter** display (±50 cents, green within ±2 cents) or **strobe** (a wheel that spins in the direction of the error and stops when the note is in tune). A4 reference adjustable from 415 to 466 Hz.

**CPU** (separate thread, active only while the tuner is open, never in the audio callback): about 1 ms every 40 ms (1 core of the test PC).

> These figures come from synthetic signals. A real guitar has a sharper attack, body resonances and pickup noise: final calibration has to be done with a real instrument.

## Technical choices

| Component | Choice | Why |
|---|---|---|
| Audio I/O | **Google Oboe 1.11** (AAudio, exclusive MMAP when available) | Google's official library for low-latency audio; full duplex, with non-blocking input reads inside the output callback. |
| Neural inference | **NeuralAmpModelerCore v0.6.0** (the official NAM engine, MIT) | It's the reference engine for A2: it loads A2 `.nam` files natively, includes the A2 *fast path* (`NAM_ENABLE_A2_FAST`) with hand-written kernels, and handles Lite/Full from the same file ("slimmable" model). RTNeural doesn't implement the A2 architecture (convolutional head, mixed kernels, slimmable container). |
| Precision | **float32 everywhere** (`NAM_SAMPLE_FLOAT`) | With ARM64 NEON it processes 4 samples per instruction; audio doesn't need double precision. |
| Player pitch/speed | **Signalsmith Stretch 1.4.0** (MIT) | High quality, header-only, already used by Qt Multimedia; Rubber Band (GPL) and SoundTouch (LGPL) were ruled out by the project's licensing policy. |
| Effects | **Own code** (like the rest of the app) | No third-party effect code; portable to iOS/macOS. Algorithms from the literature: RBJ filters, Giannoulis-Massberg-Reiss compressor, Dattorro plate, FDN with a Householder matrix, polyphase elliptic half-band filters. |
| UI | Kotlin + Jetpack Compose | Interface drawn in Compose with 2 skins, Classic M and Classic F (Minimal and Night are still in the code but can't be selected, `docs/DECISIONI.md` §7z29), with no XML layouts or extra libraries: knobs, pedals and raised/inset surfaces are reusable components. The "Palco" typography is the same in every skin (`docs/DECISIONI.md` §7z30): titles and labels in Big Shoulders and Big Shoulders Stencil (page titles), body text in Atkinson Hyperlegible Next; between Classic M and Classic F only the colours change (gold / aluminium titles). Variable fonts in `assets/fonts` (SIL OFL 1.1), downloaded by `scripts/fetch_fonts.sh` (CI does it by itself; if they're missing, the system font is used). Dedicated portrait layout (bottom bar) and landscape layout (side rail, two columns). |
| Build | AGP 9.4 (built-in Kotlin), Gradle 9.6, CMake, prefab | The current configuration recommended by Google. |

### Real-time optimizations
- Audio callback **with no locks, no allocations, no logging**. Parameters via `std::atomic`, read once per block.
- Model loading (JSON parsing, network construction, prewarm) **off the audio thread**; the swap goes through an atomic pointer, and the old model is freed only after the audio thread confirms. Verified with AddressSanitizer and ThreadSanitizer.
- On-the-fly, thread-safe **A2-Lite ↔ A2-Full** switching (handled by NAM Core).
- **Flush-to-zero** of denormals on the audio thread (reverb and delay tails don't slow down the CPU).
- Sample rate: "Auto" follows the interface (48 kHz, the NAM models' rate, if it supports it). Streams always open at the interface's true rate (Android reports it from Android 14): if you choose 44.1 kHz and the interface runs at 48 kHz, the engine runs at 44.1 kHz and does the conversion itself (`RateConverter`: 32-tap polyphase, ~0.7 ms in total) instead of leaving two conversions to Android and Oboe.
- **ADPF** performance hints enabled (the system raises the CPU clock based on the callback's load).
- Native code always at `-O3` (Debug builds included), only the `arm64-v8a` and `x86_64` ABIs, 16 KB pages (Android 15+).
- An effect that's switched off uses no CPU; switching effects on and off crossfades without clicks.

### Measured load (offline test, 1 x86 core of the build server, 96-sample blocks at 48 kHz)

| Configuration | Load on 1 core |
|---|---|
| All effects on, no NAM | ~2% |
| **All effects + 2× A2-Lite** | ~5% |
| All effects + 2× A2-Full | ~22% |

(Measured with tape delay + multi-head + ping-pong + shimmer, shimmer reverb, ensemble, 12-stage phaser, 4x drive.)

On a phone the figures are higher (it depends heavily on the SoC). **A2-Lite is the default**; running two Full models is realistic only on high-end phones. The actual load is shown in the app ("CPU").

## Project structure

```
Nam-A2-on-Android/
├── .github/workflows/android.yml     CI: PC tests and Kotlin logic tests; debug APK only on request
├── scripts/setup_deps.sh             downloads NAM Core v0.6.0 + Eigen + Signalsmith Stretch/Linear
├── scripts/fetch_fonts.sh            downloads the interface fonts (Big Shoulders, Atkinson Hyperlegible Next)
├── scripts/mattfig_pack.py           writes the mattfig pack presets (app/src/main/assets/mattfig/index.json)
├── docs/                             technical decisions and interface design
├── docs/tutorial/                    texts and generator of the in-app tutorial (writes app/src/main/assets/tutorial, §7z57)
├── LICENSE / THIRD_PARTY_NOTICES.md  the project's license (GPLv3; MIT up to v0.2.0, in `LICENSE.MIT`) and third-party components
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
        │   ├── tone/ModelDownload.kt  downloading and recognizing .nam/.zip from the built-in browser (pure)
        │   ├── ui/Tone3000Dialog.kt   full-screen TONE3000 window
        │   ├── tuner/TunerController.kt chromatic tuner: preferences, readings
        │   ├── rig/                   pedalboard and Easy knobs (pure Kotlin, tested with JUnit)
        │   │   ├── Blocks.kt          blocks, the parameters of each, moves, mono/stereo
        │   │   ├── Rig.kt             per-type memory (Drive/Boost), presets, preset storage
        │   │   ├── DragSlots.kt       list reordered by dragging: slot math
        │   │   ├── Scenes.kt          scenes inside the preset: values, selection, kept tempo, compact format
        │   │   └── MiniJson.kt        minimal JSON for presets and assignments
        │   ├── midi/
        │   │   ├── MidiLogic.kt       MIDI decoding, assignments, long press, MIDI learn (pure Kotlin, tested)
        │   │   ├── BleMidiLogic.kt    Bluetooth device list, log texts, scan limits (pure, tested)
        │   │   ├── Performance.kt     Performance view: pedalboard setup, modes, switches (pure, tested)
        │   │   └── MidiController.kt  MidiManager: USB; Bluetooth LE: scan, verified connection, reconnection
        │   ├── rec/                   recording: sessions and takes (Session.kt, pure and tested), RecordingController, SessionLoop (session loop and loop passes), M4aEncoder; video: VideoRecorder (CameraX), VideoMuxer, VideoSync/VideoSettings (pure and tested)
        │   ├── playalong/             play-along player, Metronome
        │   ├── loop/                  loop station (§7z43): LoopStation (settings, state, saving), LoopKeys (LOOP, REC/PLAY and STOP keys, 1-switch looper)
        │   │   ├── AudioDecoder.kt    decoding (MediaCodec) + waveform peaks and RMS, drawing scale
│   │   ├── Practice.kt        track analysis, keys, beat grid, loops in bars, speed trainer, per-song memory (pure, tested)
        │   │   └── PlayerController.kt player state and commands (transport, loop, pitch, speed, BPM, saved loops)
        │   ├── ui/                    Compose interface
        │   │   ├── Theme.kt           skin tokens (Classic M and F are selectable) and "Palco" fonts
        │   │   ├── NeuDraw.kt         raised/inset shadows
        │   │   ├── Components.kt      knob, pedal, chip, switch, meter, icons, titles (page, section, card)
        │   │   ├── StableText.kt      texts that change without moving anything: fixed-width digits, reserved space
        │   │   ├── NamApp.kt          shell: top bar, navigation, dialogs
        │   │   ├── TutorialScreen.kt  tutorial over the app: index, chapters, X to close (Settings › Tutorial, §7z57)
        │   │   ├── Wide*.kt           landscape interface for phones and tablets (§7z56, Amp page §7z58): WideKit measures and building blocks, WideFrame frame and plate, WideApp which page is shown, then one file per page
        │   │   ├── RigScreen.kt       Board with Pre / Amp / Post tabs, Setup view (the whole chain), series/parallel
        │   │   ├── BoardWidgets.kt    identical tiles (drawing only), tabs, Output tile
        │   │   ├── DragGrid.kt        pedal grid: tap, double tap, press and hold to move within the section
        │   │   ├── EasyScreen.kt      Live mode: sound, NAM knobs, big pedals, scenes
        │   │   ├── SceneStrip.kt      the preset's scene strip (Live and Setup) and name/colour dialog
        │   │   ├── PerformanceScreen.kt Performance view: switch tiles, modes, setup
        │   │   ├── PresetDialog.kt    preset page (global and single effect): list, ⋮ menu, drag to reorder
        │   │   ├── MidiPanel.kt       MIDI controllers: connection, Program Change, assignments
        │   │   ├── MidiDeviceList.kt  controller in use with the arrow, collapsible Bluetooth scan list
        │   │   ├── AmpScreen.kt       NAM models, Lite/Full, drive/volume
        │   │   ├── FxScreens.kt       all the effects (Delay with TAP, Simple/Advanced/dComp Compressor with curve)
        │   │   ├── PlayerScreen.kt    player: waveform, times, zoom, Tempo / Key / Loop tabs
        │   │   ├── RecScreen.kt       Rec page: timeline, takes, re-amping, latency, export
        │   │   ├── TunerScreen.kt     chromatic tuner: ±50 cent scale or strobe (TunerStrobe.kt)
        │   │   ├── AudioScreen.kt     Settings page: USB interface, channel, buffer, skin, MIDI, backup
        │   │   └── PlayerHost.kt      UI <-> logic contract
        │   ├── NativeEngine.kt        JNI functions + parameter IDs
        │   ├── AudioDevices.kt        device list (every useful type, USB docks included), sample rate, channels to open
        │   └── audio/                 per-interface memory (StartMemory), silent input (InputCheck), unregistered USB interfaces (UsbAudioCheck), USB-MIDI packets (UsbMidi): pure Kotlin, tested; UsbDriver (the app's USB driver) and UsbMidiIn (the interface's MIDI port)
        └── cpp/
            ├── CMakeLists.txt
            ├── engine/AudioEngine.*   Oboe full duplex, high-priority callback, automatic buffer, start attempts
            ├── engine/InputBridge.h   input bridge: measured headroom, drift compensation, gaps without clicks, per-channel levels
            ├── engine/RateConverter.h sample-rate conversion (exact polyphase) when the interface runs at a different rate from the engine
            ├── engine/SignalCheck.h   signal check for diagnostics: jumps, invalid values, over 0 dBFS
            ├── engine/BlackBox.*      black box: one file per audio session, written while you play (read by scripts/scatola_usb.py)
            ├── engine/LatencyPolicy.h pure rules (Auto buffer, ADPF, order of attempts); MmapPolicy: Android 16 MMAP policy
            ├── engine/EffectChain.*   effect chain (independent of Android)
            ├── engine/Metronome.*     metronome (§7z39): synthesized clicks, free or on the beats (BeatList.h) of the track and the session
            ├── engine/LoopStation.*   loop station (§7z43): in-memory looper, first pass free or on the metronome, undoable layers
            ├── engine/NamSlot.*       A2 loading and lock-free swap
            ├── engine/Params.h        parameters shared with Kotlin
            ├── dsp/                   NoiseGate, Compressor, Boost, Drive (+Oversampler), Equalizer,
            │                          Chorus, Phaser, PitchShifter, Octaver + PolyOctave (filter bank for Poly mode),
            │                          Delay, Reverb, Convolver + IrLoader (IR), Rotary (Leslie),
            │                          Pad (spectral sustain) + RealFft
            ├── player/                BackingPlayer (transport, loop, stretch), TrackBuffer, SincResampler, TrackAnalyzer (BPM, beats, key, tuning)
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
3. Install the APK (it's signed with the runner's debug key: to install over a previous version you need the same
   key, see *APK signing* below).

### Option B — Android Studio
1. `./scripts/setup_deps.sh` (downloads NAM Core, Eigen and Signalsmith at the pinned versions; if you skip it, CMake downloads them by itself on the first build).
2. Open the folder in Android Studio (a recent version that supports AGP 9.4) and press Run. The SDK manager installs the NDK and CMake automatically.

From the command line: `./gradlew assembleRelease` → `app/build/outputs/apk/release/`.

### Engine tests on PC
```
./scripts/setup_deps.sh
cmake -S tests/host -B build-host && cmake --build build-host -j
./build-host/dsp_tests app/src/main/cpp/third_party/NeuralAmpModelerCore/example_models/A2.nam
./build-host/player_tests
./build-host/analyzer_tests
./build-host/loop_tests
./build-host/station_tests
./build-host/tuner_tests
./build-host/ir_tests
./build-host/utf_tests
./build-host/bridge_tests
./build-host/usb_latency_tests
./build-host/engine_tests
```
`bridge_tests` exercises the input bridge with simulated interfaces (MMAP 48 kHz, 44.1 kHz with 96/89 blocks, shared 96/192 with jitter, drift up to ±1000 ppm with and without timestamps, wrong timestamps, 10 ms blocks, input and output stalls, 4 channels, silence; `BRIDGE_SEED=n` changes the cases), the sample-rate converter (accuracy, aliasing, blocks of every size) and the signal check (jumps, invalid values). `engine_tests` runs the real engine with a simulated interface in place of Oboe/AAudio: order and memory of the start attempts, exclusive mode that fails, automatic buffer with xruns, "Minimum latency" with the engine running, channels, silence, interface unplugged, 44.1 kHz with the interface stuck at 48 kHz (also with drift) and input and output at different rates, signal checks at the four points of the path (it needs the Oboe source, downloaded by `setup_deps.sh`).
`usb_latency_tests` measures the real latency of the app's USB driver with a simulated interface that has its own internal buffers: start-up, stream interruptions, realigning the interface, the queue that grows, faults (`docs/DECISIONI.md` §7z45).
`ir_tests` checks partitioned convolution against direct convolution (lengths from 1 to 9000 taps, random block sizes, in place, after reset), the exact delay, WAV reading (PCM 8/16/24/32, float 32/64, extensible, truncated file), resampling (sine, anti-alias), preparation (initial silence, trimming with a fade, unit energy) and the cost. `utf_tests` checks the JNI bridge's text conversions (standard UTF-8 and Modified UTF-8 ↔ UTF-16: emoji, null, invalid bytes).
`tuner_tests` (synthetic strings: inharmonic partials, pluck, decay, noise; `TUNER_SEED=n` changes the random cases) checks: chromatic from B0 to E6 at 44.1/48/96 kHz, silence and noise, holding the reading, note changes, diagnostic logging; zero allocations on the audio thread, audio/analysis/UI concurrency, CPU.
`pnam_tests` (parametric NAMs) uses third-party parametric models that aren't in the repository: see the header of `tests/host/pnam_tests.cpp`.
`player_tests` checks: bit-exact copy at the same rate, resampler quality (SNR ~90 dB, aliasing < −80 dB from 96 kHz), jumps/pause without clicks, exact A-B loop period and a continuous splice, ±12 semitone pitch, 0.75x speed without a pitch change, alignment after a jump, end of track, playback during decoding, **zero allocations on the audio thread**, swapping the track with the audio thread running, CPU. `analyzer_tests` checks synthetic tracks (clicks; a band with kick, snare, hi-hat, bass and chords; 22–48 kHz): BPM within 0.6, beats within 25 ms, downbeat in 4/4, major and minor keys, tuning within 3 cents (432 Hz too), half/double between 72 and 175 BPM, drifting tempo, noise and silence; `player_tests` also checks the loop-pass counter. `loop_tests` checks the session loop (exact content with the 10 ms crossfade, no gaps, marks on A), takes that grow while they're recorded and play from the next pass, track changes without gaps, recording a pass from the session and from the Player, the hand-over from the Player to the session without clicks, continuous-overdub layers, the Player's A marks at 48/44.1 kHz and 0.8× speed, and the metronome (free click with the accent, clicks exactly on the track's beats also slowed down and in the loop, a looping session with no double click at the jump, the count-in of the loop on the metronome, no burst when going back to free time). `station_tests` checks the loop station: a free first pass (length between the presses, seamless splice) timed on the events, the metronome with count-in, snapping back to the bar just passed and ending at the end of the bar with latency, clicks without gaps, overdub over several passes, One pass, Replace, undo and redo with crossfades, deleting by holding the key, layers summed on the audio thread, stop, clear, saving to WAV, memory released, **zero allocations on the audio thread**.

`dsp_tests` checks, among other things: default order bit-identical to the previous fixed chain, NAMs in series/parallel with blend (linear test models), non-adjacent NAMs always in series, reordering while playing without clicks, 60 random orders, compressor curve (error < 0.6 dB), attack, drive aliasing reduction, exact echo/multi-head/ping-pong timing, shimmer pitch, Shimmer pitch shifter without grain-rate wobble and at constant power, Swell, octaves growing in the tail, stability of delays and reverbs at extreme settings (30 s), levels matched across reverb types, 400 random parameter combinations, trails after switching off, phaser rate identical with blocks of every size, CPU load of the full chain.

Kotlin logic (pedalboard, per-type memory, presets, MIDI): `./gradlew testDebugUnitTest` (also in CI).

> If Gradle can't find `com.google.oboe:oboe:1.11.0`, set `oboe = "1.10.0"` in `gradle/libs.versions.toml`: the API used is the same.

## Usage
The first time you open the app a short tutorial starts: go through it or tap **Skip**. You can open it again, chapter by chapter, from **Settings › Tutorial**.

1. Connect the USB audio interface with an OTG adapter (preferably a powered one) and plug the guitar into any input: in **Settings › Guitar channel** you choose between IN1…IN8, and a meter for each channel shows where the signal is coming in. If you plug in the interface while the audio is already running, the app switches to it automatically.
2. Allow the **microphone** (record audio) permission: Android treats the USB input as a microphone. Nothing is recorded or saved unless you record a take.
3. Choose the input and output (the USB interface is selected automatically) and press **Start**.
4. Load a `.nam` file with **Load .nam**, or tap **TONE3000**: the site opens full screen; find a profile and tap *Download*, and the file goes straight into NAM 1 or NAM 2 (a `.zip` works too: if it contains several models, or models and IRs, the **whole folder** goes into the Library under the profile's name and the first model is loaded into the slot). Choose **A2-Lite** or **A2-Full**.
5. The **Board** has three tabs: **Pre** (before the NAMs), **Amp** (the two NAMs and the series/parallel connection), **Post** (after the NAMs, plus the **Output** level), with identical tiles in two columns. Tap = on/off, double tap = open its controls, press and hold = the tile lifts and you can move it within its tab (this changes the order of the chain). **Setup** shows the whole chain: tap = remove or put back a block, press, hold and drag = move it, even to another tab (the tabs follow the position of the NAMs); the NAMs are highlighted. The global preset is shown at the top: ◀ ▶ to browse presets, *Preset* to open their page. Turn knobs by dragging vertically; double tap = default value. Set the gate until the idle hum disappears, then adjust the model's drive/volume and the effects.
6. **Tap tempo** (Effects › Delay): tap TAP at least twice in time; the delay follows the chosen subdivision. Turning the Time knob by hand switches back to free time.
7. **Backing tracks**: in **Studio** tap **Load › Audio track**, then ▶. Skip with ±N s (1/3/5/10 s steps), or tap the waveform to jump to a point; with **Snap** on (loop bar) − and + jump from one grid line to the next and the playhead stops only on the lines; − and + zoom the waveform (pinching works too), *All* shows the whole song, *Follow* keeps the playhead in view. Press **A** and **B** while listening to create the loop (it switches on automatically), drag the markers on the waveform to fine-tune them, and *Go to A* restarts with the chosen pre-roll. Below the transport, the **Tempo** (±1 BPM, speed), **Key** (semitones, cents, *Tune to 440*) and **Loop** (bars, saved loops, speed trainer) tabs, then the backing volume.
8. **Tuner**: tap the tuning fork at the top and play one string at a time: the indicator moves to the center (green = within ±2 cents); with the strobe, the wheel stops when the note is in tune. "Mute the output" silences guitar and backing while you tune.
9. **Audio problems** (won't start, freezes, the interface stops responding): go to **Settings › Diagnostics › Save diagnostic report** and attach the file to your bug report. If the engine stops responding for 12 s, a window shows exactly where it got stuck. The report includes the **black box** of your latest audio sessions (`docs/DECISIONI.md` §7z46): the app records it by itself while you play (phone pauses, interruptions, MIDI messages, when you touched the screen, temperature and battery; no audio) and keeps it on the phone after you close the app, so you can save the report the next day.
10. **Live / Setup mode** (button under the title, or **Settings › Mode**): Live shows the sound selector (the global presets, ◀ ▶), three knobs for each NAM, the big pedals (tap = on/off, double tap = edit, press and hold = move within its Pre / Amp / Post section) and the scenes; along the bottom: Rig, Scene, Performance, Tuner, Studio, Settings. **Editor** adds and deletes pedals and scenes and saves the preset (there are no separate snapshots any more: a preset is the whole sound). **Scenes inside the preset** (up to 8): each scene is a complete sound, that is every knob and every pedal on or off; NAM models, IRs and pedal order belong to the preset, so changing scene doesn't reload anything. Changes apply to the scene you're hearing, or to all scenes with "All scenes"; the tapped tempo is kept when you change scene; a preset always opens on its first scene. The scene strip is also on the Rig page and in the Setup view (tap the active scene = name, color, delete; + = copy of the scene you're hearing). **Classic M / Classic F** skins are in **Settings › Appearance** (a fresh install starts with **Classic M**; users of Minimal or Night, which can no longer be selected, are moved to Classic M). When you rotate the phone you get the **landscape interface** without interrupting the audio: side bar, plate at the top and pages designed for phones and tablets (DECISIONI §7z56).
11. **Backing tracks from YouTube**: **Studio › Load › YouTube**, then paste the link (or use "Paste from clipboard") and tap **Open in Player**. The app downloads the video's audio (NewPipeExtractor) and the Player handles it like an imported track: key (semitones and cents), speed, waveform, A-B loop, mix with your guitar. Another checkbox asks whether to **also download the video**: picture only (at most 360p, about 5 MB per minute), shown muted above the waveform and kept in time with the Player: it follows speed changes, jumps and the A-B loop, while the sound is the processed audio. A checkbox asks whether to **keep a copy in the app** (about 1 MB per minute; the saved tracks are listed in the same window, with Delete, and reopen offline); without it only the last download stays in the cache. This is meant for material of your own (for example your band's recordings): YouTube's terms of service don't allow downloading its content, and YouTube changes things often, so if an error says it can't get the audio, update the app. "Tracks" switches back to local files.
12. **Recording**: in **Studio** press **Record** (guitar and, if a track is loaded, the backing). In a new session the first take also records the backing; in a session that already has tracks, the new take is layered on top of them, starting from the playhead. "Amp" on a take re-amps it through the current amp and effects. **Measure** (latency compensation), with a cable from the headphone output to the interface input, makes takes sample-accurate. **Export…** saves WAV or M4A wherever you like. **Video** (in Studio): turn on the switch, allow camera access, choose camera, quality and frame rate, and check the framing in the preview (if it's rotated, use **Rotate 90°**); recording then captures the picture too. After Stop tap **Watch**: the video already has the app's audio; if the sound seems early or late, adjust the sync with − / + (once per phone); if the picture isn't upright, press **Rotate 90°** as many times as needed, then **Save to Movies**. With a loop on (on the track or on the session), **Rec** records on the loop: pick **One pass** or **Continuous overdub** in the loop bar under the waveform. The **Metronome** gives a click, free or on the beats of the track and the session; without a track, **Loop on the metronome** makes Rec start with a bar of count-in and record on a loop of bars.
13. **Loop station** (live, with your feet): assign a controller key to **Loop station · LOOP** (MIDI learn, «Learn» on the page itself, or «Dedicated key» in Performance). LOOP opens the loop station from any page (also the ⟳ in Studio). On the page, pick the **REC/PLAY** switch among the pedalboard keys (default: the first, the second if the first is LOOP) or with «Learn»: while the loop station is open it only does REC/PLAY, and gets its normal function back when you exit. REC/PLAY: record the first pass, press again to close it and hear it loop, then each press opens and closes a layer. LOOP: tap = stop, double tap = clear, hold = exit. An optional **STOP** switch (default: the first free key; ✕ = none): tap = stop, hold = clear. Tap the A, B, C… keys to pick their role. **1-switch looper**: assign a key to «1-switch looper» (MIDI learn in the settings, «Learn» on the page, or a Performance key) and it works while you stay on the page you're on, with the settings already saved in the loop station: tap = rec, play, overdub; double tap = stop (an overdub just opened is dropped; a first pass that just started is cleared); hold 1 s = delete the last overdub, or clear the loop when it's stopped; the ⟳ at the top shows its state. In the page settings (saved): metronome with count-in, Overdub / One pass / Replace, exit that stops the loop or keeps it looping, REC/PLAY hold 1 s to delete the last overdub. **Save as Studio session** takes the loop to Studio.
14. The output **Buffer** defaults to **Auto**: it starts low, grows by one burst automatically if crackles (xruns) occur, and remembers the setting for that interface. You can also fix it at 1–4 bursts. If **CPU** goes above 80%, switch to A2-Lite or use fewer effects.

**Minimum latency** (Settings page, next to the buffer): a 1-burst buffer and zero input headroom; both increase automatically, in small steps, if crackles or dropouts occur. It also works on phones without an exclusive audio path (latency stays higher there, but the sound doesn't break up).

**Input and clock drift.** Between input and output sits a bridge (`engine/InputBridge.h`) that measures at start-up how much headroom the audio blocks actually need, compensates the drift between the two clocks (measured from the timestamps of both streams, usually a few ppm) with inaudible speed corrections, and crossfades over dropouts instead of clicking. Without drift, samples pass through untouched. On the Settings page, under "Engine", you'll find the audio path (exclusive/shared, MMAP), estimated latency, input headroom, drift and dropouts; the diagnostic report includes all of this, plus the connected USB interfaces.

**44.1 kHz.** On recent phones many USB interfaces stay at 48 kHz even when you ask for 44.1 (for example a Galaxy S24 with a Zoom H4n or a Tascam US-20x20): Android would then convert the output and Oboe the input, and the sound crackles. The app opens the interface at its true rate and does the conversion itself (~0.7 ms extra); under "Engine" you'll see "Interface at 48000 Hz: the app converts to 44100 Hz". If Android is still converting somewhere, "Android is converting" lets you know.

**Per-interface memory.** For each input/output pair the app remembers which start mode works and the buffer and headroom it needs, so next time it starts straight away with the right settings (this is reset after an app or Android update).

**If the input is silent**, the app tells you why: Android is muting the app (another app is using the microphone, or microphone access is turned off), the signal is on another channel, the interface sends only silence, or no data is arriving. **If the interface doesn't show up** (it's connected over USB but Android doesn't expose it as an audio device: power, "class compliant" mode, "Disable USB audio routing" in Developer options), the app detects this from the USB descriptors and tells you.

Tips: use headphones or monitors connected to the interface (not Bluetooth, which adds 150–300 ms of latency); "exclusive (MMAP)" shown at the top means you're on the lowest-latency path.

## Input meter and guided setup
The **IN** meter (at the top of the Settings page) changes color: dim bar = too low, normal = good, orange = hot, red = clipping. A marker holds the highest peak (1.5 s) and an LED stays lit for 2 s after clipping. **Tapping the meter** starts the guided setup: play hard for 5 seconds, the app measures the peak and offers "Apply (±N dB)" for the input gain (target: −12 dB peak). The peak is measured after the input gain: if the interface itself clips earlier, the app can't detect it and warns you about this.

## Backup
On the **Settings** page, in the **Backup** card: **Export** saves a `.zip` file (wherever you choose) with settings, effect values, presets (global and single effect), chain order, MIDI mappings, tuner settings, and **Library models and IRs with their folders and categories**. **Restore…** reads a backup file: **Merge** adds files and presets without touching yours (if the id is the same, yours is kept); **Replace** also applies the backup's settings and presets. Library files are never deleted. After a restore the app closes: just open it again.

Deliberately left out: **recorded sessions**, the selected audio interface, Bluetooth devices and measured latencies (all tied to this phone). The format is documented in the `README.txt` inside the zip (settings by name, JSON presets, original `.nam`/`.wav` files) and is designed to be readable on other platforms too. Third-party models (for example from TONE3000) are included in your backup as files: keep them for personal use and respect their licenses.

## Model and IR library
Every `.nam` model and every `.wav` IR you load (from a file or from TONE3000) is copied into the app's storage, in the "Library" (buttons on the Amp page): presets can always find them, and you can reload them from there without hunting for the file.

**Folders and categories.** A download with several files (a TONE3000 zip) becomes a folder named after the profile: it expands and collapses in the list and can be deleted in one go. Each file or folder can have a **category** (Guitar, Bass, Other; more than one if needed), and the Library can be filtered by category. The category comes from the **tags on the TONE3000 page** at download time; it's never guessed from the name (a "Bassman" is a guitar amp). Without tags it stays under "No category" and you can assign one by hand with the 🏷 button.

**Readable list.** The Library opens full screen. Names are shown cleaned up (without `.nam`/`.wav` and without underscores), inside folders the prefix shared by every file is hidden, there's a **search** (ignoring case and accents, matching all words) and the category filters wrap instead of being cut off. The file in use is marked with ●; a folder can be **renamed** (✎) and the presets that use it keep working. The actual file names don't change: only the way they're displayed. Tapping a sound loads it **without closing the Library**, so you can audition one after another; to return to the home screen press Back (or ✕).

## IR pedal
A pedalboard block with a **standalone IR** (`.wav` file, up to 2 s) that you can place anywhere in the chain. Right after the model it works as a cab or the body of an acoustic instrument (**Mix 100%**); at the end of the chain it works as a **convolution reverb** (**Mix 20–40%**). It has a switch, **Mix** (original ↔ IR), **Level** (−24…+12 dB) and the same length selector as the models' IRs. The signal stays mono or stereo as it was; if it's stereo, both channels go through the same IR. The IR is remembered and saved in the global presets, and session export uses it. When the pedal is off it uses no CPU. Limitations: the IR is mono (a stereo file is downmixed to mono), so a convolution reverb's output is mono if the incoming signal was mono.

## Privacy
No data leaves the phone unless you send it yourself (a diagnostic report or a take that you share). No account, ads, usage statistics or crash-reporting services; the network is used only by the TONE3000 window and by the YouTube audio download, both started by you.

## Languages
The interface is in **English** (base language) and **Italian**. The strings are in `app/src/main/res/values/strings.xml` and `values-it/strings.xml`, and in the code they're read with `T.s(R.string.key, arguments…)`. To add a language: a `values-xx/strings.xml` folder with the same keys and a line in `res/xml/locales_config.xml`. `python3 tests/check_strings.py` (also in CI) checks keys, placeholders and arguments. The diagnostic report stays in Italian. Details in `docs/DECISIONI.md` §7g.

## If the USB interface won't start

Sometimes Android's audio service hangs while opening a USB interface (seen with the H4): apps can't fix this, and usually the phone has to be restarted. The app detects it, retries once, then explains what to do (unplug the interface, restart the phone, plug it back in) instead of silently falling back to the phone's microphone. The diagnostic report includes the reason for the previous exit and the log saved at the first failure.

## Roadmap
- Foreground service to keep playing with the screen off.
- Tuner: calibration on real guitar and bass recordings.
- Player: saved loops for each track, playlists, count-in.
- Rec: punch-in (re-recording part of a take), metronome, speed/key changes applied to takes too.
- Video: recording with the screen off (camera foreground service), optional HEVC, tap to focus.
- Input level calibration (dBu) using the level metadata included in A2 files.
- Dedicated resampling for devices that don't support 48 kHz.
- **iOS / macOS**: `EffectChain`, `NamSlot` and `dsp/` are portable C++ with no Android dependencies. Porting mainly means replacing `AudioEngine` with a Core Audio render callback (`AVAudioEngine` / AudioUnit) and writing the UI in SwiftUI; alternatively, Compose Multiplatform to share the interface too.

## Documentation

These documents are in Italian.

- [`docs/DECISIONI.md`](docs/DECISIONI.md): technical choices and licenses, and the reasoning behind them
- [`docs/ANALISI.md`](docs/ANALISI.md): project analysis, issues and proposals
- [`docs/COMPATIBILITA-USB.md`](docs/COMPATIBILITA-USB.md): interfaces, phones and USB driver tests
- [`docs/design/`](docs/design/) and [`docs/tutorial/`](docs/tutorial/): interface design and the in-app tutorial's generator

## License
The app is released under the **GNU GPL v3**: see [`LICENSE`](LICENSE). It includes NewPipeExtractor (GPLv3) for the YouTube feature, so the app as a whole is GPLv3. Up to v0.2.0 the code was released under the MIT license (text in [`LICENSE.MIT`](LICENSE.MIT)); those releases stay MIT. Third-party files and libraries
remain under their own licenses: list and texts in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Third-party licenses
NewPipeExtractor — GPLv3 (with nanojson — MIT, jsoup — MIT, Rhino — MPL 2.0, protobuf-javalite — BSD 3-Clause and desugar_jdk_libs — GPLv2 with Classpath Exception) · NeuralAmpModelerCore — MIT (including the stock `A2.nam` model, MIT, in `app/src/main/assets/factory/`) · Eigen — MPL 2.0 · Oboe — Apache 2.0 · Signalsmith Stretch and Signalsmith Linear — MIT · NeuralAudio (parametric NAMs) — MIT, with math_approx — BSD 3-Clause · Big Shoulders, Big Shoulders Stencil and Atkinson Hyperlegible Next — SIL Open Font License 1.1 (downloaded with their licenses into `app/src/main/assets/fonts/`). The effects are the project's own original code (the half-band coefficients are computed with the public Valenzuela–Constantinides algorithm, the same one used by HIIR, WTFPL).

## APK signing

There's no signing key in the repository. Without any configuration, builds are signed with the debug key. To sign with your own
key (so every new build installs over the previous one without losing presets and settings), set
`NAM_KEYSTORE_FILE`, `NAM_KEYSTORE_PASSWORD`, `NAM_KEY_ALIAS` and `NAM_KEY_PASSWORD` as environment variables or in your
`~/.gradle/gradle.properties`. Keep the keystore out of the repository (`*.jks` and `*.keystore` are in `.gitignore`).
The `versionCode` comes from the CI run number.
