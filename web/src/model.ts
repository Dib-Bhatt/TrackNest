import { clampTo, defaultFx, defaultSynth, FX_SCHEMA, SYNTH_SCHEMA, type FxParams, type SynthPatch } from './audio/params';
import { DEFAULT_FX, fxPreset } from './audio/presets';

export interface Note { t: number; d: number; n: number; v: number } // seconds from clip start, midi note, velocity 0..1
interface ClipBase { id: string; start: number; length: number }
export interface AudioClip extends ClipBase { kind: 'audio'; blobId: string; offset: number; fadeIn?: boolean; fadeOut?: boolean }
export interface NoteClip extends ClipBase { kind: 'notes'; notes: Note[] }
export type Clip = AudioClip | NoteClip;

/** voice/guitar/bass record the mic (or an audio interface) through their FX; audio = imported files; synth = notes. */
export type TrackKind = 'voice' | 'guitar' | 'bass' | 'synth' | 'audio';
export const KIND_LABEL: Record<TrackKind, string> = { voice: 'Voice', guitar: 'Guitar', bass: 'Bass', synth: 'Synth', audio: 'Audio' };
export interface Track {
  id: string; name: string; kind: TrackKind; color: number;
  volume: number; pan: number; mute: boolean; solo: boolean;
  fx: FxParams; fxName: string; synth: SynthPatch; synthName: string;
  clips: Clip[];
}
export interface Project {
  id: string; name: string; bpm: number; latencyMs: number; createdAt: number; updatedAt: number; tracks: Track[];
  beatsPerBar: number; clickVolume: number; inputGainDb: number; noiseReduction: boolean; monitor: boolean;
}

export const COLORS = ['#a78bfa', '#f472b6', '#38bdf8', '#34d399', '#fbbf24', '#fb7185', '#818cf8', '#2dd4bf'];
export const uid = () => crypto.randomUUID();

export function newProject(name: string): Project {
  const now = Date.now();
  return { id: uid(), name, bpm: 100, latencyMs: 0, createdAt: now, updatedAt: now, tracks: [], beatsPerBar: 4, clickVolume: 0.6, inputGainDb: 0, noiseReduction: false, monitor: false };
}

export function newTrack(kind: TrackKind, index: number): Track {
  const fxName = DEFAULT_FX[kind] ?? 'Dry';
  return {
    id: uid(), name: `${KIND_LABEL[kind]} ${index + 1}`, kind, color: index % COLORS.length,
    volume: 0.8, pan: 0, mute: false, solo: false, fx: { ...(fxPreset(fxName)?.fx ?? defaultFx()) }, fxName,
    synth: defaultSynth(), synthName: 'Init', clips: [],
  };
}

const num = (v: unknown, lo: number, hi: number, def: number) => (typeof v === 'number' && Number.isFinite(v) ? Math.min(hi, Math.max(lo, v)) : def);
const KINDS: TrackKind[] = ['voice', 'guitar', 'bass', 'synth', 'audio'];
/** Fills fields added in later versions and clamps every FX/synth value (also used for restored backups). */
export function normalizeProject(raw: Project): Project {
  return {
    ...raw,
    bpm: num(raw.bpm, 40, 240, 100), latencyMs: num(raw.latencyMs, 0, 400, 0),
    beatsPerBar: num(raw.beatsPerBar, 1, 12, 4), clickVolume: num(raw.clickVolume, 0, 1, 0.6),
    inputGainDb: num(raw.inputGainDb, 0, 36, 0), noiseReduction: raw.noiseReduction === true, monitor: raw.monitor === true,
    tracks: (Array.isArray(raw.tracks) ? raw.tracks : []).map((t) => ({
      ...t, kind: KINDS.includes(t.kind) ? t.kind : 'audio',
      fx: clampTo<FxParams>(FX_SCHEMA, t.fx), synth: clampTo<SynthPatch>(SYNTH_SCHEMA, t.synth),
      clips: Array.isArray(t.clips) ? t.clips : [],
    })),
  };
}

export const clipEnd = (c: Clip) => c.start + c.length;
export const projectEnd = (p: Project) => Math.max(0, ...p.tracks.flatMap((t) => t.clips.map(clipEnd)));

/** Notes of `clip` whose absolute start falls in [from, to), with absolute times, cut at the clip end. */
export function notesInWindow(clip: NoteClip, from: number, to: number): Note[] {
  const out: Note[] = [];
  for (const nt of clip.notes) {
    const t = clip.start + nt.t;
    if (t >= from && t < to && nt.t < clip.length) out.push({ ...nt, t, d: Math.min(nt.d, clip.length - nt.t) });
  }
  return out;
}

export const recordsAudio = (t: Track) => t.kind === 'voice' || t.kind === 'guitar' || t.kind === 'bass' || t.kind === 'audio';
export const audible = (t: Track, anySolo: boolean) => !t.mute && (!anySolo || t.solo);
