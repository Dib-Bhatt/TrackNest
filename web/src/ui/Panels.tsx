import { useEffect, useRef, useState } from 'react';
import { clampTo, FX_BLEND, FX_MODULES, FX_SCHEMA, panLabel, SYNTH_SCHEMA, type Schema, type FxParams, type SynthPatch } from '../audio/params';
import { FX_PRESETS, SYNTH_PRESETS, type FxPreset } from '../audio/presets';
import { engine } from '../audio/engine';
import { detectPitch, noteFor } from '../audio/tuner';
import { COLORS, recordsAudio, type Project, type Track, type TrackKind } from '../model';
import {
  deleteMyPreset, download, exportPresetFile, favTones, toggleFavTone, importPresetFile, myFxPresets, mySynthPresets, renameMyPreset, saveFxPreset, saveSynthPreset,
} from '../storage';
import { FieldControl, PresetBrowser, Slider, Toggle } from './controls';

export type TrackEdit = (id: string, patch: Partial<Track>, coalesce?: string) => void;
type Say = (msg: string) => void;

export function PanControl({ t, onEdit }: { t: Track; onEdit: TrackEdit }) {
  return (
    <Slider label="Pan" value={t.pan} min={-1} max={1} step={0.01} def={0} fromCenter color={COLORS[t.color]}
      format={panLabel} onChange={(v) => onEdit(t.id, { pan: Math.round(v * 100) / 100 }, `pan:${t.id}`)} />
  );
}

export function Mixer({ tracks, onEdit }: { tracks: Track[]; onEdit: TrackEdit }) {
  if (!tracks.length) return <p className="dim pad">Add a track to see it here.</p>;
  return (
    <div className="mixer">
      {tracks.map((t) => (
        <div key={t.id} className="strip" style={{ borderTopColor: COLORS[t.color] }}>
          <strong className="strip-name">{t.name}</strong>
          <Slider label="Volume" value={t.volume} min={0} max={1.5} step={0.01} def={0.8} color={COLORS[t.color]}
            format={(v) => (v <= 0.001 ? '-∞ dB' : `${(20 * Math.log10(v)).toFixed(1)} dB`)}
            onChange={(v) => onEdit(t.id, { volume: v }, `vol:${t.id}`)} />
          <PanControl t={t} onEdit={onEdit} />
          <div className="row">
            <Toggle label="Mute" on={t.mute} onChange={(v) => onEdit(t.id, { mute: v })} />
            <Toggle label="Solo" on={t.solo} onChange={(v) => onEdit(t.id, { solo: v })} />
          </div>
        </div>
      ))}
      <p className="dim hint">Double-click any slider to reset it. Pan runs from L 100 to R 100.</p>
    </div>
  );
}

function PresetFileButtons({ kind, mine, say, onImported }: { kind: 'synth' | 'fx'; mine: { name: string }[]; say: Say; onImported: () => void }) {
  const file = useRef<HTMLInputElement>(null);
  return (
    <>
      <button className="btn ghost" disabled={!mine.length} onClick={() => download(exportPresetFile(kind, mine), `tracknest-${kind}-presets.json`)}>Export my presets</button>
      <button className="btn ghost" onClick={() => file.current?.click()}>Import presets</button>
      <input ref={file} type="file" accept="application/json,.json" hidden onChange={async (e) => {
        const f = e.target.files?.[0];
        e.target.value = '';
        if (!f) return;
        try { say(`Imported ${importPresetFile(kind, await f.text())} preset(s).`); onImported(); }
        catch (err) { say(err instanceof Error ? err.message : 'That file could not be read.'); }
      }} />
    </>
  );
}

function usePresetList<T>(read: () => T[]) {
  const [list, setList] = useState(read);
  return [list, () => setList(read())] as const;
}

function askName(current: string): string | null {
  const n = window.prompt('Preset name', current)?.trim().slice(0, 40);
  return n ? n : null;
}

function Group({ title, keys, schema, values, onSet, color }: { title: string; keys: string[]; schema: Schema; values: Record<string, unknown>; onSet: (k: string, v: number | string | boolean) => void; color: string }) {
  return (
    <section className="card">
      <h4>{title}</h4>
      {keys.map((k) => <FieldControl key={k} name={k} field={schema[k]} value={values[k]} onChange={(v) => onSet(k, v)} color={color} />)}
    </section>
  );
}

const SYNTH_GROUPS: [string, (keyof SynthPatch)[]][] = [
  ['Oscillators', ['wave1', 'oct1', 'wave2', 'oct2', 'semi2', 'fine2', 'mix2', 'sub', 'noise']],
  ['Unison & FM', ['unison', 'detune', 'spread', 'fm', 'fmRatio']],
  ['Filter', ['filterType', 'cutoff', 'res', 'envAmt', 'fA', 'fD', 'fS', 'fR']],
  ['Amp', ['aA', 'aD', 'aS', 'aR', 'velSens', 'gain']],
  ['Motion', ['lfoTarget', 'lfoRate', 'lfoDepth', 'glide']],
];

export function SynthPanel({ t, onEdit, say }: { t: Track; onEdit: TrackEdit; say: Say }) {
  const [mine, refresh] = usePresetList(mySynthPresets);
  const color = COLORS[t.color];
  const set = (k: string, v: number | string | boolean) =>
    onEdit(t.id, { synth: clampTo<SynthPatch>(SYNTH_SCHEMA, { ...t.synth, [k]: v }), synthName: t.synthName.endsWith('*') ? t.synthName : `${t.synthName}*` }, `syn:${t.id}:${k}`);
  return (
    <div className="panel-body">
      <div className="panel-head">
        <h3>{t.synthName}</h3>
        <button className="btn" onClick={() => {
          const name = askName(t.synthName.replace(/\*$/, ''));
          if (!name) return;
          saveSynthPreset({ name, group: 'My presets', patch: t.synth }); refresh();
          onEdit(t.id, { synthName: name }); say(`Saved “${name}” to My presets.`);
        }}>Save preset</button>
        <PresetFileButtons kind="synth" mine={mine} say={say} onImported={refresh} />
      </div>
      <PresetBrowser presets={SYNTH_PRESETS} mine={mine} current={t.synthName}
        onPick={(p) => onEdit(t.id, { synth: { ...p.patch }, synthName: p.name })}
        onRename={(from) => { const n = askName(from); if (n) { renameMyPreset('synth', from, n); refresh(); } }}
        onDelete={(n) => { if (confirm(`Delete “${n}”?`)) { deleteMyPreset('synth', n); refresh(); } }} />
      <div className="cards">
        {SYNTH_GROUPS.map(([title, keys]) => <Group key={title} title={title} keys={keys} schema={SYNTH_SCHEMA} values={t.synth as unknown as Record<string, unknown>} onSet={set} color={color} />)}
      </div>
    </div>
  );
}

const TONE_TABS = ['Favorites', 'My tones', 'Guitar', 'Bass', 'Vocal', 'Acoustic', 'Keyboard FX'] as const;
type ToneTab = (typeof TONE_TABS)[number];
const TAB_FOR: Record<TrackKind, ToneTab> = { guitar: 'Guitar', bass: 'Bass', voice: 'Vocal', synth: 'Keyboard FX', audio: 'Vocal' };
const GENRES = [...new Set(FX_PRESETS.map((x) => x.genre).filter((g): g is string => !!g))];

/** Android-style tone browser: category tabs, guitar genre chips, favourites (star) and the user's saved tones. */
function ToneBrowser({ kind, mine, current, onPick, onRename, onDelete }: {
  kind: TrackKind; mine: FxPreset[]; current: string; onPick: (p: FxPreset) => void; onRename: (n: string) => void; onDelete: (n: string) => void;
}) {
  const [tab, setTab] = useState<ToneTab>(TAB_FOR[kind]);
  const [genre, setGenre] = useState<string | null>(null);
  const [favs, setFavs] = useState(favTones);
  const all = [...FX_PRESETS, ...mine];
  const list = tab === 'Favorites' ? all.filter((x) => favs.has(x.name)) : tab === 'My tones' ? mine
    : FX_PRESETS.filter((x) => x.group === tab && (tab !== 'Guitar' || !genre || x.genre === genre));
  return (
    <div className="presets">
      <div className="chips">
        {TONE_TABS.map((g) => <button key={g} className={`chip ${g === tab ? 'on' : ''}`} onClick={() => setTab(g)}>{g}</button>)}
      </div>
      {tab === 'Guitar' && (
        <div className="chips genres">
          <button className={`chip small ${genre === null ? 'on' : ''}`} onClick={() => setGenre(null)}>All styles</button>
          {GENRES.map((g) => <button key={g} className={`chip small ${g === genre ? 'on' : ''}`} onClick={() => setGenre(g)}>{g}</button>)}
        </div>
      )}
      <div className="preset-grid">
        {list.length === 0 && <p className="dim">{tab === 'Favorites' ? 'Tap ☆ on any tone to keep it here.' : 'Nothing here yet. Tweak a tone and press “Save tone”.'}</p>}
        {list.map((x) => (
          <div key={x.group + x.name} className={`preset ${x.name === current ? 'on' : ''}`}>
            <button className="preset-name" onClick={() => onPick(x)}>{x.name}<small>{x.genre ?? x.group}</small></button>
            <span className="preset-actions">
              <button aria-label={`${favs.has(x.name) ? 'Unfavourite' : 'Favourite'} ${x.name}`} aria-pressed={favs.has(x.name)} onClick={() => setFavs(toggleFavTone(x.name))}>{favs.has(x.name) ? '★' : '☆'}</button>
              {x.group === 'My presets' && <>
                <button aria-label={`Rename ${x.name}`} onClick={() => onRename(x.name)}>✎</button>
                <button aria-label={`Delete ${x.name}`} onClick={() => onDelete(x.name)}>✕</button>
              </>}
            </span>
          </div>
        ))}
      </div>
    </div>
  );
}

export function FxPanel({ t, onEdit, say }: { t: Track; onEdit: TrackEdit; say: Say }) {
  const [mine, refresh] = usePresetList(myFxPresets);
  const color = COLORS[t.color];
  const set = (k: string, v: number | string | boolean) =>
    onEdit(t.id, { fx: clampTo<FxParams>(FX_SCHEMA, { ...t.fx, [k]: v }), fxName: t.fxName.endsWith('*') ? t.fxName : `${t.fxName}*` }, `fx:${t.id}:${k}`);
  return (
    <div className="panel-body">
      <div className="panel-head">
        <h3>{t.name} · {t.fxName}</h3>
        <button className="btn" onClick={() => {
          const name = askName(t.fxName.replace(/\*$/, ''));
          if (!name) return;
          saveFxPreset({ name, group: 'My presets', fx: t.fx }); refresh();
          onEdit(t.id, { fxName: name }); say(`Saved “${name}” to My tones.`);
        }}>Save tone</button>
        <PresetFileButtons kind="fx" mine={mine} say={say} onImported={refresh} />
      </div>
      <ToneBrowser kind={t.kind} mine={mine} current={t.fxName}
        onPick={(x) => onEdit(t.id, { fx: { ...x.fx }, fxName: x.name })}
        onRename={(from) => { const n = askName(from); if (n) { renameMyPreset('fx', from, n); refresh(); } }}
        onDelete={(n) => { if (confirm(`Delete “${n}”? Tracks already using it keep their sound.`)) { deleteMyPreset('fx', n); refresh(); } }} />
      <div className="blend-row">
        <FieldControl name="blend" field={FX_BLEND.blend} value={t.fx.blend} onChange={(v) => set('blend', v)} color={color} />
        <span className="dim">Blend mixes the whole chain with your dry signal.</span>
      </div>
      <div className="cards">
        {FX_MODULES.map((m) => {
          const onKey = `${m.id}_on`;
          const switchable = onKey in m.fields;
          const on = switchable ? (t.fx[onKey] as boolean) : true;
          return (
            <section key={m.id} className={`card ${on ? '' : 'off'}`}>
              <h4>{switchable ? <Toggle label={m.name} on={on} onChange={(v) => set(onKey, v)} /> : m.name}</h4>
              {on && Object.keys(m.fields).filter((k) => k !== onKey).map((k) =>
                <FieldControl key={k} name={k} field={m.fields[k]} value={t.fx[k]} onChange={(v) => set(k, v)} color={color} />)}
            </section>
          );
        })}
      </div>
    </div>
  );
}

/** Live level of the input, drawn without re-rendering React. */
function InputMeter() {
  const bar = useRef<HTMLDivElement>(null);
  useEffect(() => {
    let raf = 0, held = 0;
    const loop = () => {
      const v = engine.inputPeak();
      held = Math.max(v, held * 0.92);
      if (bar.current) {
        bar.current.style.width = `${Math.min(100, held * 100)}%`;
        bar.current.style.background = held > 0.95 ? '#ff5a6e' : held > 0.7 ? '#fbbf24' : 'var(--accent)';
      }
      raf = requestAnimationFrame(loop);
    };
    loop();
    return () => cancelAnimationFrame(raf);
  }, []);
  return <div className="meter" role="meter" aria-label="Input level"><div ref={bar} /></div>;
}

export function InputPanel({ p, track, onChange, onTuner }: {
  p: Project; track: Track | null; onChange: (patch: Partial<Project>, coalesce?: string) => void; onTuner: () => void;
}) {
  const live = track && recordsAudio(track);
  return (
    <div className="panel-body">
      <div className="panel-head">
        <h3>Input {live ? `→ ${track.name}` : ''}</h3>
        <button className="btn ghost" onClick={onTuner}>Tuner</button>
      </div>
      <div className="cards">
        <section className="card">
          <h4>Microphone / audio interface</h4>
          <Slider label="Input gain" value={p.inputGainDb} min={0} max={36} step={0.5} def={0} unit="dB" onChange={(v) => onChange({ inputGainDb: v }, 'ingain')} />
          <Toggle label="Noise reduction" on={p.noiseReduction} onChange={(v) => onChange({ noiseReduction: v })} />
          <p className="dim hint">Low cut at 80 Hz plus a gentle gate for hum and hiss. Applied to what you record.</p>
          <InputMeter />
          <p className="dim hint">The meter moves while the mic is on (monitoring, tuner or recording).</p>
        </section>
        <section className="card">
          <h4>Monitoring</h4>
          <Toggle label="Hear input through track FX" on={p.monitor} onChange={(v) => onChange({ monitor: v })} />
          <p className="dim hint">
            {live ? `You hear ${track.name} through its amp and effects while you play. ` : 'Select a voice, guitar or bass track to monitor it. '}
            Use headphones to avoid feedback. Recordings are kept dry, so you can change the tone later.
          </p>
        </section>
        <section className="card">
          <h4>Latency</h4>
          <Slider label="Recording latency fix" value={p.latencyMs} min={0} max={400} step={1} def={0} unit="ms" onChange={(v) => onChange({ latencyMs: v }, 'lat')} />
          <button className="btn ghost" onClick={async () => { await engine.init(); onChange({ latencyMs: Math.min(400, engine.reportedLatencyMs()) }); }}>Use reported latency</button>
          <p className="dim hint">If recordings land late against the beat, raise this until they line up.</p>
        </section>
      </div>
    </div>
  );
}

/** Chromatic tuner on the live input. */
export function Tuner({ onClose }: { onClose: () => void }) {
  const [read, setRead] = useState<{ name: string; octave: number; cents: number; hz: number } | null>(null);
  useEffect(() => {
    let id = 0, last = 0;
    const tick = () => {
      const s = engine.inputSamples();
      const hz = s ? detectPitch(s.data, s.rate) : 0;
      if (hz > 0) { last = performance.now(); setRead({ ...noteFor(hz), hz }); }
      else if (performance.now() - last > 1200) setRead(null);
    };
    id = window.setInterval(tick, 60);
    return () => clearInterval(id);
  }, []);
  const c = read ? Math.max(-50, Math.min(50, read.cents)) : 0;
  const inTune = read && Math.abs(read.cents) < 5;
  return (
    <div className="modal" role="dialog" aria-label="Tuner" onClick={onClose}>
      <div className="modal-card tuner" onClick={(e) => e.stopPropagation()}>
        <h3>Tuner</h3>
        <div className={`tuner-note ${inTune ? 'ok' : ''}`}>{read ? <>{read.name}<sub>{read.octave}</sub></> : '–'}</div>
        <div className="tuner-scale"><div className="tuner-needle" style={{ left: `${50 + c}%` }} /></div>
        <p className="dim">{read ? `${read.hz.toFixed(1)} Hz · ${read.cents >= 0 ? '+' : ''}${read.cents.toFixed(0)} cents` : 'Play a single string…'}</p>
        <p className="dim">Standard tuning: E A D G B E</p>
        <button className="btn" onClick={onClose}>Done</button>
      </div>
    </div>
  );
}
