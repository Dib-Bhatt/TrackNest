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

- **Synths**: 2-osc polyphonic synth with unison/supersaw, sub, noise, FM, filter + envelope, LFO and glide. Presets include leads, keys, pads, bass and plucks.
- **Keyboard & guitar FX**: EQ, compressor, drive, lo-fi/bitcrush, filter, phaser, flanger, chorus, tremolo, rotary, ping-pong delay and reverb.
- **Your own presets**: tweak any synth or FX chain, hit **Save preset**, and it's kept in your browser. Use **Export my presets** / **Import presets** to share them as `.json`.
- **Record**: from your mic, the computer keyboard (A–; row, Z/X octave), the on-screen piano, or a MIDI keyboard.
- **Mix**: volume, pan, mute, solo, metronome, count-in, undo/redo.
- **Export**: WAV 16-bit or 24-bit. Rendering runs on **your** computer, in your browser. Nothing is uploaded.

Projects and presets are stored in your browser (IndexedDB/localStorage). Clearing site data removes them, so export your presets to keep a backup.

## Build from source

- Android: open the project in Android Studio and run `./gradlew assembleRelease`.
- Web: `cd web && npm install && npm run dev`, or `npm run build` to build the site.
