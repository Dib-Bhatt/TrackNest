# TrackNest

A multitrack recorder for Android and the web. Record, layer synths and FX, mix, and export, all on your own device.

## ⬇️ Download for Android

### [**Download TrackNest-1.0.apk**](https://github.com/Dib-Bhatt/TrackNest/raw/main/TrackNest-1.0.apk)

That link starts the download right away (about 6 MB). You don't need the "View raw" button.

**Install:**
1. Open the downloaded `TrackNest-1.0.apk` on your phone.
2. If Android asks, allow your browser or file manager to install unknown apps.
3. Tap **Install**. No root or developer options needed. Android 8.0 or newer.

## 🌐 Use it in your browser

### [**Open TrackNest Web**](https://dib-bhatt.github.io/TrackNest/)

Works in Chrome, Edge and Firefox on desktop and Android. Click **Install app** to add it like a normal app; it also works offline.

Same instruments and tones as the Android app, plus synths:

- **Tracks**: Voice, Guitar, Bass and Synth. Record from your mic or audio interface, with input gain, noise reduction, a level meter and monitoring through the track's FX (use headphones).
- **Guitar & bass rig**: 9 amp models (Clean, Crunch, Lead, Bass, Chime, Plexi, Hi-gain, Metal, Jazz), 5 cabinets, and pedals: gate, wah, compressor, boost, overdrive, distortion, fuzz, octaver, acoustic sim, EQ, phaser, flanger, tremolo, vibrato, chorus, lo-fi, delay (digital/tape/ping-pong, tempo sync) and reverb (room/hall/plate/spring/shimmer).
- **Tones**: all 79 Android tones — 61 guitar tones across 18 styles, plus bass, vocal and acoustic tones — and 14 keyboard FX. Star favourites, save your own.
- **Tuner**: chromatic tuner from your mic input.
- **Synths**: 2-osc polyphonic synth with unison/supersaw, sub, noise, FM, filter + envelope, LFO and glide. Presets include leads, keys, pads, bass and plucks.
- **Your own presets**: tweak any synth or FX chain, hit **Save preset** / **Save tone**, and it's kept in your browser. Use **Export my presets** / **Import presets** to share them as `.json`.
- **Record**: from your mic, the computer keyboard (A–; row, Z/X octave), the on-screen piano, or a MIDI keyboard.
- **Edit & mix**: trim, split, fade in/out, duplicate, repeat clips; volume, pan, mute, solo, metronome (beats per bar, click volume), count-in, undo/redo.
- **Backup**: back up all projects to one file and restore them on any browser.
- **Export**: WAV 16-bit or 24-bit. Rendering runs on **your** computer, in your browser. Nothing is uploaded.

Projects and presets are stored in your browser (IndexedDB/localStorage). Clearing site data removes them, so export your presets to keep a backup.

## Build from source

- Android: open the project in Android Studio and run `./gradlew assembleRelease`.
- Web: `cd web && npm install && npm run dev`, or `npm run build` to build the site.
