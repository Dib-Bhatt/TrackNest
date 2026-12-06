import { useRef, useState } from 'react';
import { clampTo, FX_MODULES, FX_SCHEMA, panLabel, SYNTH_SCHEMA, type Schema, type FxParams, type SynthPatch } from '../audio/params';
import { FX_PRESETS, SYNTH_PRESETS } from '../audio/presets';
import { COLORS, type Track } from '../model';
import {
  deleteMyPreset, download, exportPresetFile, importPresetFile, myFxPresets, mySynthPresets, renameMyPreset, saveFxPreset, saveSynthPreset,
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

export function FxPanel({ t, onEdit, say }: { t: Track; onEdit: TrackEdit; say: Say }) {
  const [mine, refresh] = usePresetList(myFxPresets);
  const color = COLORS[t.color];
  const set = (k: string, v: number | string | boolean) =>
    onEdit(t.id, { fx: clampTo<FxParams>(FX_SCHEMA, { ...t.fx, [k]: v }), fxName: t.fxName.endsWith('*') ? t.fxName : `${t.fxName}*` }, `fx:${t.id}:${k}`);
  return (
    <div className="panel-body">
      <div className="panel-head">
        <h3>{t.fxName}</h3>
        <button className="btn" onClick={() => {
          const name = askName(t.fxName.replace(/\*$/, ''));
          if (!name) return;
          saveFxPreset({ name, group: 'My presets', fx: t.fx }); refresh();
          onEdit(t.id, { fxName: name }); say(`Saved “${name}” to My presets.`);
        }}>Save preset</button>
        <PresetFileButtons kind="fx" mine={mine} say={say} onImported={refresh} />
      </div>
      <PresetBrowser presets={FX_PRESETS} mine={mine} current={t.fxName}
        onPick={(p) => onEdit(t.id, { fx: { ...p.fx }, fxName: p.name })}
        onRename={(from) => { const n = askName(from); if (n) { renameMyPreset('fx', from, n); refresh(); } }}
        onDelete={(n) => { if (confirm(`Delete “${n}”?`)) { deleteMyPreset('fx', n); refresh(); } }} />
      <div className="cards">
        {FX_MODULES.map((m) => {
          const onKey = `${m.id}_on`;
          const on = t.fx[onKey] as boolean;
          return (
            <section key={m.id} className={`card ${on ? '' : 'off'}`}>
              <h4><Toggle label={m.name} on={on} onChange={(v) => set(onKey, v)} /></h4>
              {on && Object.keys(m.fields).filter((k) => k !== onKey).map((k) =>
                <FieldControl key={k} name={k} field={m.fields[k]} value={t.fx[k]} onChange={(v) => set(k, v)} color={color} />)}
            </section>
          );
        })}
      </div>
    </div>
  );
}
