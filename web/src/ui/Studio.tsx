import { useCallback, useEffect, useRef, useState } from 'react';
import { engine, peaks as computePeaks, renderMix } from '../audio/engine';
import { KIND_LABEL, newTrack, normalizeProject, recordsAudio, uid, type Clip, type Note, type Project, type Track, type TrackKind } from '../model';
import { download, getBlob, putBlob, saveProject } from '../storage';
import { KEYMAP, Piano, Toggle } from './controls';
import { FxPanel, InputPanel, Mixer, SynthPanel, Tuner, type TrackEdit } from './Panels';
import { Timeline } from './Timeline';

type Tab = 'mixer' | 'sound' | 'fx' | 'keys' | 'input';
const fmt = (s: number) => `${Math.floor(s / 60)}:${(s % 60).toFixed(1).padStart(4, '0')}`;

export function Studio({ initial, onBack }: { initial: Project; onBack: () => void }) {
  const [p, setP] = useState(() => normalizeProject(initial));
  const [tuner, setTuner] = useState(false);
  const undo = useRef<string[]>([]), redo = useRef<string[]>([]), lastKey = useRef<string | undefined>();
  const [selTrack, setSelTrack] = useState<string | null>(initial.tracks[0]?.id ?? null);
  const [selClip, setSelClip] = useState<string | null>(null);
  const [cursor, setCursor] = useState(0);
  const [px, setPx] = useState(60);
  const [tab, setTab] = useState<Tab>(initial.tracks[0]?.kind === 'synth' ? 'keys' : 'fx');
  const [playing, setPlaying] = useState(false);
  const [recording, setRecording] = useState(false);
  const [metro, setMetro] = useState(false);
  const [countIn, setCountIn] = useState(true);
  const [octave, setOctave] = useState(4);
  const [held, setHeld] = useState<Set<number>>(new Set());
  const [msg, setMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [peaks, setPeaks] = useState(new Map<string, Float32Array>());
  const [durations, setDurations] = useState(new Map<string, number>());
  const rec = useRef<{ from: number; trackId: string; media?: MediaRecorder; chunks: Blob[]; notes: Note[]; open: Map<number, Note> } | null>(null);
  const pRef = useRef(p); pRef.current = p;
  const say = useCallback((m: string) => { setMsg(m); window.setTimeout(() => setMsg((x) => (x === m ? null : x)), 4000); }, []);

  // ---- project state, undo, autosave ----
  const commit = useCallback((next: Project, coalesce?: string) => {
    if (!coalesce || coalesce !== lastKey.current) {
      undo.current.push(JSON.stringify(pRef.current));
      if (undo.current.length > 100) undo.current.shift();
      redo.current = [];
    }
    lastKey.current = coalesce;
    setP({ ...next, updatedAt: Date.now() });
  }, []);
  const editTrack: TrackEdit = useCallback((id, patch, coalesce) => {
    const cur = pRef.current;
    commit({ ...cur, tracks: cur.tracks.map((t) => (t.id === id ? { ...t, ...patch } : t)) }, coalesce);
  }, [commit]);
  const history = (from: typeof undo, to: typeof undo) => {
    const s = from.current.pop();
    if (!s) return;
    to.current.push(JSON.stringify(pRef.current));
    lastKey.current = undefined;
    setP(JSON.parse(s));
  };
  useEffect(() => { engine.sync(p); const id = setTimeout(() => saveProject(p), 400); return () => clearTimeout(id); }, [p]);

  // ---- load recordings ----
  const addBuffer = useCallback((blobId: string, buf: AudioBuffer) => {
    engine.buffers.set(blobId, buf);
    setPeaks((m) => new Map(m).set(blobId, computePeaks(buf, Math.min(20000, Math.ceil(buf.duration * 200)))));
    setDurations((m) => new Map(m).set(blobId, buf.duration));
  }, []);
  useEffect(() => {
    (async () => {
      for (const t of initial.tracks) for (const c of t.clips) {
        if (c.kind !== 'audio' || engine.buffers.has(c.blobId)) continue;
        const b = await getBlob(c.blobId);
        if (b) try { addBuffer(c.blobId, await engine.decode(b)); } catch { say('One recording could not be decoded.'); }
      }
    })();
    return () => { engine.stop(); engine.closeMic(); };
  }, [initial, addBuffer, say]);

  const track = p.tracks.find((t) => t.id === selTrack) ?? null;
  const tunerRef = useRef(false); tunerRef.current = tuner;

  // ---- live input: monitor the selected voice/guitar/bass track through its FX ----
  const monitorId = p.monitor && track && recordsAudio(track) ? track.id : null;
  useEffect(() => {
    if (!monitorId) { engine.monitor(null); if (!rec.current && !tunerRef.current) engine.closeMic(); return; }
    engine.openMic(pRef.current.inputGainDb, pRef.current.noiseReduction)
      .then(() => engine.monitor(monitorId))
      .catch(() => { say('Microphone access was blocked, so monitoring is off.'); commit({ ...pRef.current, monitor: false }); });
  }, [monitorId, say, commit]);
  useEffect(() => { engine.setInput(p.inputGainDb, p.noiseReduction); }, [p.inputGainDb, p.noiseReduction]);
  const openTuner = async () => {
    try { await engine.openMic(p.inputGainDb, p.noiseReduction); setTuner(true); }
    catch { say('Microphone access was blocked. Allow it in the browser’s address bar to use the tuner.'); }
  };
  const closeTuner = () => { setTuner(false); if (!monitorId && !rec.current) engine.closeMic(); };

  // ---- transport ----
  const stopAll = useCallback(async () => {
    const r = rec.current;
    const pos = engine.position;
    engine.stop();
    setPlaying(false);
    if (r) {
      rec.current = null;
      setRecording(false);
      if (r.media) {
        const done = new Promise<void>((res) => r.media!.addEventListener('stop', () => res(), { once: true }));
        r.media.stop();
        await done;
        if (!pRef.current.monitor && !tunerRef.current) engine.closeMic();
        const blob = new Blob(r.chunks, { type: r.media.mimeType });
        try {
          const buf = await engine.decode(blob);
          const blobId = uid();
          await putBlob(blobId, blob);
          addBuffer(blobId, buf);
          const offset = Math.min(buf.duration, pRef.current.latencyMs / 1000);
          const clip: Clip = { id: uid(), kind: 'audio', blobId, start: r.from, offset, length: buf.duration - offset };
          const cur = pRef.current;
          commit({ ...cur, tracks: cur.tracks.map((t) => (t.id === r.trackId ? { ...t, clips: [...t.clips, clip] } : t)) });
          setSelClip(clip.id);
        } catch { say('The recording could not be read. Try again.'); }
      } else {
        for (const n of r.open.values()) { n.d = Math.max(0.05, pos - r.from - n.t); r.notes.push(n); }
        if (r.notes.length) {
          const length = Math.max(...r.notes.map((n) => n.t + n.d)) + 0.05;
          const clip: Clip = { id: uid(), kind: 'notes', start: r.from, length, notes: r.notes.sort((a, b) => a.t - b.t) };
          const cur = pRef.current;
          commit({ ...cur, tracks: cur.tracks.map((t) => (t.id === r.trackId ? { ...t, clips: [...t.clips, clip] } : t)) });
          setSelClip(clip.id);
        } else say('No notes were played, so nothing was recorded.');
      }
      setCursor(r.from);
    } else if (pos > 0) setCursor(pos);
  }, [addBuffer, commit, say]);

  const play = async () => {
    if (playing) return stopAll();
    engine.metronome = metro;
    await engine.play(cursor);
    setPlaying(true);
  };

  const record = async () => {
    if (recording || playing) return stopAll();
    const t = pRef.current.tracks.find((x) => x.id === selTrack);
    if (!t) return say('Add or select a track first.');
    await engine.init();
    const lead = countIn ? (60 / p.bpm) * p.beatsPerBar : 0;
    const r: NonNullable<typeof rec.current> = { from: cursor, trackId: t.id, chunks: [], notes: [], open: new Map() };
    if (recordsAudio(t)) {
      let stream: MediaStream;
      try { stream = await engine.openMic(p.inputGainDb, p.noiseReduction); }
      catch { return say('Microphone access was blocked. Allow it in the browser’s address bar and try again.'); }
      r.media = new MediaRecorder(stream);
      r.media.ondataavailable = (e) => e.data.size && r.chunks.push(e.data);
    }
    rec.current = r;
    engine.metronome = metro || countIn;
    await engine.play(cursor, lead);
    if (r.media) window.setTimeout(() => { if (rec.current === r) r.media!.start(); }, lead * 1000 + 60);
    setPlaying(true); setRecording(true);
  };

  // ---- notes from keyboard / piano / MIDI ----
  const noteOn = useCallback((n: number, v: number) => {
    const t = pRef.current.tracks.find((x) => x.id === selTrack);
    if (!t || t.kind !== 'synth') return;
    engine.init().then(() => engine.noteOn(t.id, n, v));
    setHeld((h) => new Set(h).add(n));
    const r = rec.current;
    if (r && !r.media && r.trackId === t.id && engine.position >= r.from) {
      const prev = r.open.get(n);
      if (prev) { prev.d = Math.max(0.03, engine.position - r.from - prev.t); r.notes.push(prev); }
      r.open.set(n, { t: engine.position - r.from, d: 0, n, v });
    }
  }, [selTrack]);
  const noteOff = useCallback((n: number) => {
    if (selTrack) engine.noteOff(selTrack, n);
    setHeld((h) => { const x = new Set(h); x.delete(n); return x; });
    const r = rec.current, o = r?.open.get(n);
    if (r && o) { o.d = Math.max(0.03, engine.position - r.from - o.t); r.notes.push(o); r.open.delete(n); }
  }, [selTrack]);

  const downKeys = useRef(new Set<string>());
  useEffect(() => {
    const down = downKeys.current; // must survive re-renders, or key-ups get lost
    const typing = (e: KeyboardEvent) => e.target instanceof HTMLElement && /INPUT|SELECT|TEXTAREA/.test(e.target.tagName) && (e.target as HTMLInputElement).type !== 'range';
    const kd = (e: KeyboardEvent) => {
      if (typing(e) || e.metaKey) return;
      const k = e.key.toLowerCase();
      if (e.ctrlKey) {
        if (k === 'z') { e.preventDefault(); e.shiftKey ? history(redo, undo) : history(undo, redo); }
        if (k === 'y') { e.preventDefault(); history(redo, undo); }
        return;
      }
      if (k === ' ') { e.preventDefault(); if (!e.repeat) document.getElementById('play-btn')?.click(); return; }
      if ((k === 'delete' || k === 'backspace') && selClip) { deleteClip(); return; }
      if (k === 'z' || k === 'x') { setOctave((o) => Math.max(1, Math.min(7, o + (k === 'z' ? -1 : 1)))); return; }
      const i = KEYMAP.indexOf(k);
      if (i >= 0 && !down.has(k)) { down.add(k); noteOn(12 * (octave + 1) + i, 0.8); }
    };
    const ku = (e: KeyboardEvent) => {
      const k = e.key.toLowerCase(), i = KEYMAP.indexOf(k);
      if (down.delete(k) && i >= 0) noteOff(12 * (octave + 1) + i);
    };
    window.addEventListener('keydown', kd); window.addEventListener('keyup', ku);
    return () => { window.removeEventListener('keydown', kd); window.removeEventListener('keyup', ku); };
  });

  const connectMidi = async () => {
    if (!navigator.requestMIDIAccess) return say('This browser has no Web MIDI. Try Chrome or Edge.');
    try {
      const access = await navigator.requestMIDIAccess();
      let n = 0;
      access.inputs.forEach((inp) => {
        n++;
        inp.onmidimessage = (m) => {
          const [st, note, vel] = m.data ?? [];
          if ((st & 0xf0) === 0x90 && vel > 0) noteOnRef.current(note, vel / 127);
          else if ((st & 0xf0) === 0x80 || (st & 0xf0) === 0x90) noteOffRef.current(note);
        };
      });
      say(n ? `Connected ${n} MIDI input(s). Play into the selected synth track.` : 'No MIDI keyboard found. Plug one in and press again.');
    } catch { say('MIDI access was blocked.'); }
  };
  const noteOnRef = useRef(noteOn); noteOnRef.current = noteOn;
  const noteOffRef = useRef(noteOff); noteOffRef.current = noteOff;

  // ---- editing ----
  const addTrack = (kind: TrackKind) => {
    const t = newTrack(kind, p.tracks.length);
    commit({ ...p, tracks: [...p.tracks, t] });
    setSelTrack(t.id); setSelClip(null);
    setTab(kind === 'synth' ? 'keys' : 'fx');
  };
  const duplicateTrack = (t: Track) => {
    const d: Track = { ...t, id: uid(), name: `${t.name} copy`.slice(0, 32), clips: [], color: p.tracks.length % 8 };
    commit({ ...p, tracks: p.tracks.flatMap((x) => (x.id === t.id ? [x, d] : [x])) });
    setSelTrack(d.id);
  };
  const clearTrack = (t: Track) => {
    if (t.clips.length && confirm(`Remove all clips from “${t.name}”? Undo brings them back.`)) commit({ ...p, tracks: p.tracks.map((x) => (x.id === t.id ? { ...x, clips: [] } : x)) });
  };
  const updateClip = (trackId: string, clip: Clip) =>
    commit({ ...p, tracks: p.tracks.map((t) => (t.id === trackId ? { ...t, clips: t.clips.map((c) => (c.id === clip.id ? clip : c)) } : t)) });
  const toggleFade = (which: 'fadeIn' | 'fadeOut') => {
    const hit = findClip();
    if (!hit || hit.c.kind !== 'audio') return say('Select an audio clip to fade.');
    updateClip(hit.t.id, { ...hit.c, [which]: !hit.c[which] });
  };
  const repeatClip = (times?: number) => {
    const hit = findClip();
    if (!hit) return say('Select a clip first.');
    const n = times ?? Math.round(Number(window.prompt('How many copies after this clip?', '3')));
    if (!(n >= 1 && n <= 64)) return;
    const copies = Array.from({ length: n }, (_, i) => ({ ...hit.c, id: uid(), start: hit.c.start + hit.c.length * (i + 1) }));
    commit({ ...p, tracks: p.tracks.map((t) => (t.id === hit.t.id ? { ...t, clips: [...t.clips, ...copies] } : t)) });
    setSelClip(copies[copies.length - 1].id);
  };
  const findClip = () => {
    for (const t of p.tracks) { const c = t.clips.find((x) => x.id === selClip); if (c) return { t, c }; }
    return null;
  };
  const deleteClip = () => {
    const hit = findClip();
    if (!hit) return;
    commit({ ...p, tracks: p.tracks.map((t) => (t.id === hit.t.id ? { ...t, clips: t.clips.filter((c) => c.id !== selClip) } : t)) });
    setSelClip(null);
  };
  const splitClip = () => {
    const hit = findClip();
    if (!hit) return say('Select a clip first.');
    const { t, c } = hit, at = cursor - c.start;
    if (at <= 0.02 || at >= c.length - 0.02) return say('Move the playhead inside the selected clip to split it.');
    const a: Clip = c.kind === 'audio' ? { ...c, length: at } : { ...c, length: at, notes: c.notes.filter((n) => n.t < at) };
    const b: Clip = c.kind === 'audio'
      ? { ...c, id: uid(), start: cursor, offset: c.offset + at, length: c.length - at }
      : { ...c, id: uid(), start: cursor, length: c.length - at, notes: c.notes.filter((n) => n.t >= at).map((n) => ({ ...n, t: n.t - at })) };
    commit({ ...p, tracks: p.tracks.map((x) => (x.id === t.id ? { ...x, clips: x.clips.flatMap((y) => (y.id === c.id ? [a, b] : [y])) } : x)) });
  };
  const quantize = () => {
    const hit = findClip();
    if (!hit || hit.c.kind !== 'notes') return say('Select a synth clip to quantize.');
    const g = 60 / p.bpm / 4;
    const notes = hit.c.notes.map((n) => ({ ...n, t: Math.round(n.t / g) * g, d: Math.max(g, Math.round(n.d / g) * g) }));
    commit({ ...p, tracks: p.tracks.map((x) => (x.id === hit.t.id ? { ...x, clips: x.clips.map((y) => (y.id === hit.c.id ? { ...hit.c, notes } : y)) } : x)) });
    say('Notes snapped to 1/16.');
  };
  const moveClip = (trackId: string, clipId: string, start: number) =>
    commit({ ...p, tracks: p.tracks.map((t) => (t.id === trackId ? { ...t, clips: t.clips.map((c) => (c.id === clipId ? { ...c, start } : c)) } : t)) });

  const fileIn = useRef<HTMLInputElement>(null);
  const importAudio = async (f: File) => {
    try {
      setBusy('Importing…');
      const buf = await engine.decode(f);
      const blobId = uid();
      await putBlob(blobId, f);
      addBuffer(blobId, buf);
      let cur = pRef.current;
      let t = cur.tracks.find((x) => x.id === selTrack && recordsAudio(x));
      if (!t) { t = { ...newTrack('audio', cur.tracks.length), name: f.name.replace(/\.[^.]+$/, '').slice(0, 32) }; cur = { ...cur, tracks: [...cur.tracks, t] }; }
      const clip: Clip = { id: uid(), kind: 'audio', blobId, start: cursor, offset: 0, length: buf.duration };
      const tid = t.id;
      commit({ ...cur, tracks: cur.tracks.map((x) => (x.id === tid ? { ...x, clips: [...x.clips, clip] } : x)) });
      setSelTrack(tid); setSelClip(clip.id);
    } catch { say('That file is not an audio format this browser can read.'); }
    finally { setBusy(null); }
  };

  const exportMix = async (bits: 16 | 24) => {
    await stopAll();
    setBusy('Rendering the mix on this computer…');
    try {
      const wav = await renderMix(pRef.current, engine.buffers, bits);
      download(wav, `${p.name || 'TrackNest'}.wav`);
      say('Export finished. The WAV is in your Downloads folder.');
    } catch (e) { say(e instanceof Error ? e.message : 'Export failed.'); }
    finally { setBusy(null); }
  };

  const getPos = useCallback(() => (engine.playing ? engine.position : null), []);

  return (
    <div className="studio">
      <header className="topbar">
        <button className="btn ghost" onClick={async () => { await stopAll(); await saveProject(pRef.current); onBack(); }}>← Projects</button>
        <input className="project-name" value={p.name} aria-label="Project name" onChange={(e) => commit({ ...p, name: e.target.value.slice(0, 60) }, 'pname')} />
        <div className="grow" />
        <button className="btn ghost" title="Undo (Ctrl+Z)" disabled={!undo.current.length} onClick={() => history(undo, redo)}>Undo</button>
        <button className="btn ghost" title="Redo (Ctrl+Shift+Z)" disabled={!redo.current.length} onClick={() => history(redo, undo)}>Redo</button>
        <button className="btn ghost" onClick={() => fileIn.current?.click()}>Import audio</button>
        <input ref={fileIn} type="file" accept="audio/*" hidden onChange={(e) => { const f = e.target.files?.[0]; e.target.value = ''; if (f) importAudio(f); }} />
        <details className="export">
          <summary className="btn">Export</summary>
          <div className="menu">
            <button onClick={() => exportMix(16)}>WAV 16-bit</button>
            <button onClick={() => exportMix(24)}>WAV 24-bit (studio)</button>
            <p className="dim">Rendered in your browser on your own computer. Nothing is uploaded.</p>
          </div>
        </details>
      </header>

      <div className="transport">
        <button id="play-btn" className={`round ${playing && !recording ? 'on' : ''}`} aria-label={playing ? 'Stop' : 'Play'} onClick={play}>{playing ? '■' : '▶'}</button>
        <button className={`round rec ${recording ? 'on' : ''}`} aria-label={recording ? 'Stop recording' : 'Record'} onClick={record}>●</button>
        <button className="round" aria-label="Back to start" onClick={() => setCursor(0)}>⏮</button>
        <span className="time">{fmt(cursor)}</span>
        <label className="bpm">BPM <input type="number" min={40} max={240} value={p.bpm} onChange={(e) => commit({ ...p, bpm: Math.min(240, Math.max(40, +e.target.value || 100)) }, 'bpm')} /></label>
        <Toggle label="Metronome" on={metro} onChange={(v) => { setMetro(v); engine.metronome = v; }} />
        <Toggle label="Count-in" on={countIn} onChange={setCountIn} />
        <label className="bpm" title="Beats per bar">Beats <input type="number" min={1} max={12} value={p.beatsPerBar} onChange={(e) => commit({ ...p, beatsPerBar: Math.min(12, Math.max(1, Math.round(+e.target.value) || 4)) }, 'bpb')} /></label>
        <label className="zoom" title="Click volume">Click <input type="range" min={0} max={1} step={0.05} value={p.clickVolume} onChange={(e) => commit({ ...p, clickVolume: +e.target.value }, 'clickvol')} /></label>
        <button className="btn ghost" onClick={openTuner}>Tuner</button>
        <div className="grow" />
        <button className="btn ghost" onClick={splitClip} disabled={!selClip}>Split</button>
        <button className="btn ghost" onClick={quantize} disabled={!selClip}>Quantize</button>
        <button className="btn ghost" onClick={() => toggleFade('fadeIn')} disabled={!selClip}>Fade in</button>
        <button className="btn ghost" onClick={() => toggleFade('fadeOut')} disabled={!selClip}>Fade out</button>
        <button className="btn ghost" onClick={() => repeatClip(1)} disabled={!selClip}>Duplicate</button>
        <button className="btn ghost" onClick={() => repeatClip()} disabled={!selClip}>Repeat ×N</button>
        <button className="btn ghost" onClick={deleteClip} disabled={!selClip}>Delete clip</button>
        <label className="zoom">Zoom <input type="range" min={10} max={300} value={px} onChange={(e) => setPx(+e.target.value)} /></label>
      </div>

      <Timeline project={p} px={px} cursor={cursor} getPos={getPos} selectedClip={selClip} selectedTrack={selTrack}
        peaks={peaks} durations={durations}
        onSelectClip={(id, tid) => { setSelClip(id); if (tid) setSelTrack(tid); }}
        onSelectTrack={(id) => setSelTrack(id)} onMoveClip={moveClip}
        onSeek={(t) => { if (!engine.playing) setCursor(t); }}
        onEdit={editTrack}
        onTrimClip={updateClip} onDuplicateTrack={duplicateTrack} onClearTrack={clearTrack}
        onDeleteTrack={(t) => { if (confirm(`Delete track “${t.name}” and its clips?`)) { commit({ ...p, tracks: p.tracks.filter((x) => x.id !== t.id) }); if (selTrack === t.id) setSelTrack(null); } }} />

      <div className="add-row">
        {(['voice', 'guitar', 'bass', 'synth'] as TrackKind[]).map((k) => (
          <button key={k} className="btn" onClick={() => addTrack(k)}>+ {KIND_LABEL[k]}</button>
        ))}
        <span className="dim">Tip: tap a clip to select it, then drag to move. Empty space never grabs a clip.</span>
      </div>

      <section className="panel">
        <nav className="tabs">
          {(['fx', 'input', 'keys', 'sound', 'mixer'] as Tab[]).map((x) => (
            <button key={x} className={tab === x ? 'on' : ''} onClick={() => setTab(x)}>
              {{ keys: 'Keyboard', sound: 'Synth', fx: 'Effects', mixer: 'Mixer', input: 'Input' }[x]}
            </button>
          ))}
          <span className="dim">{track ? `Selected: ${track.name}` : 'No track selected'}</span>
        </nav>
        {tab === 'mixer' && <Mixer tracks={p.tracks} onEdit={editTrack} />}
        {tab === 'input' && <InputPanel p={p} track={track} onChange={(patch, key) => commit({ ...pRef.current, ...patch }, key)} onTuner={openTuner} />}
        {tab === 'fx' && (track ? <FxPanel t={track} onEdit={editTrack} say={say} /> : <p className="dim pad">Select a track to edit its FX.</p>)}
        {tab === 'sound' && (track?.kind === 'synth' ? <SynthPanel t={track} onEdit={editTrack} say={say} /> : <p className="dim pad">Select or add a synth track to shape its sound.</p>)}
        {tab === 'keys' && (
          <div className="panel-body">
            <div className="panel-head">
              <h3>{track?.kind === 'synth' ? `${track.name} · ${track.synthName}` : 'Select a synth track to play'}</h3>
              <button className="btn ghost" onClick={() => setOctave((o) => Math.max(1, o - 1))}>Octave −</button>
              <span>C{octave}</span>
              <button className="btn ghost" onClick={() => setOctave((o) => Math.min(7, o + 1))}>Octave +</button>
              <button className="btn ghost" onClick={connectMidi}>Connect MIDI keyboard</button>
            </div>
            <Piano base={12 * (octave + 1)} active={held} onDown={noteOn} onUp={noteOff} />
            <p className="dim hint">Computer keys: A W S E D F T G Y H U J K = one octave, Z / X change octave, Space plays, Ctrl+Z undoes.</p>
          </div>
        )}
      </section>

      {tuner && <Tuner onClose={closeTuner} />}
      {(msg || busy) && <div className="toast" role="status">{busy ?? msg}</div>}
    </div>
  );
}
