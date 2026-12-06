import { defaultFx, defaultSynth, type FxParams, type SynthPatch } from './audio/params';

export interface Note { t: number; d: number; n: number; v: number } // seconds from clip start, midi note, velocity 0..1
interface ClipBase { id: string; start: number; length: number }
export interface AudioClip extends ClipBase { kind: 'audio'; blobId: string; offset: number }
export interface NoteClip extends ClipBase { kind: 'notes'; notes: Note[] }
export type Clip = AudioClip | NoteClip;

export interface Track {
  id: string; name: string; kind: 'audio' | 'synth'; color: number;
  volume: number; pan: number; mute: boolean; solo: boolean;
  fx: FxParams; fxName: string; synth: SynthPatch; synthName: string;
  clips: Clip[];
}
export interface Project { id: string; name: string; bpm: number; latencyMs: number; createdAt: number; updatedAt: number; tracks: Track[] }

export const COLORS = ['#a78bfa', '#f472b6', '#38bdf8', '#34d399', '#fbbf24', '#fb7185', '#818cf8', '#2dd4bf'];
export const uid = () => crypto.randomUUID();

export function newProject(name: string): Project {
  const now = Date.now();
  return { id: uid(), name, bpm: 100, latencyMs: 0, createdAt: now, updatedAt: now, tracks: [] };
}

export function newTrack(kind: Track['kind'], index: number): Track {
  return {
    id: uid(), name: kind === 'synth' ? `Synth ${index + 1}` : `Audio ${index + 1}`, kind, color: index % COLORS.length,
    volume: 0.8, pan: 0, mute: false, solo: false, fx: defaultFx(), fxName: 'Clean', synth: defaultSynth(), synthName: 'Init', clips: [],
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

export const audible = (t: Track, anySolo: boolean) => !t.mute && (!anySolo || t.solo);
