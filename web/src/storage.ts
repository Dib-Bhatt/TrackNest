import { clampTo, FX_SCHEMA, SYNTH_SCHEMA, type FxParams, type SynthPatch } from './audio/params';
import type { FxPreset, SynthPreset } from './audio/presets';
import type { Project } from './model';

// Everything stays in this browser: projects and recordings in IndexedDB, presets in localStorage.
let dbp: Promise<IDBDatabase> | null = null;
function db(): Promise<IDBDatabase> {
  dbp ??= new Promise((res, rej) => {
    const r = indexedDB.open('tracknest', 1);
    r.onupgradeneeded = () => { r.result.createObjectStore('projects', { keyPath: 'id' }); r.result.createObjectStore('blobs'); };
    r.onsuccess = () => res(r.result);
    r.onerror = () => rej(r.error);
  });
  return dbp;
}
async function tx<T>(store: string, mode: IDBTransactionMode, op: (s: IDBObjectStore) => IDBRequest): Promise<T> {
  const d = await db();
  return new Promise((res, rej) => {
    const r = op(d.transaction(store, mode).objectStore(store));
    r.onsuccess = () => res(r.result as T);
    r.onerror = () => rej(r.error);
  });
}

export const listProjects = () => tx<Project[]>('projects', 'readonly', (s) => s.getAll());
export const saveProject = (p: Project) => tx<void>('projects', 'readwrite', (s) => s.put(p));
export const putBlob = (id: string, b: Blob) => tx<void>('blobs', 'readwrite', (s) => s.put(b, id));
export const getBlob = (id: string) => tx<Blob | undefined>('blobs', 'readonly', (s) => s.get(id));
export async function deleteProject(p: Project) {
  for (const t of p.tracks) for (const c of t.clips) if (c.kind === 'audio') await tx('blobs', 'readwrite', (s) => s.delete(c.blobId));
  await tx('projects', 'readwrite', (s) => s.delete(p.id));
}

// ---- user presets ----
const SYN_KEY = 'tn.synthPresets', FX_KEY = 'tn.fxPresets';
const cleanName = (n: unknown) => (typeof n === 'string' ? n.trim().slice(0, 40) : '');

function load<T>(key: string, fix: (x: Record<string, unknown>) => T | null): T[] {
  try {
    const arr = JSON.parse(localStorage.getItem(key) ?? '[]');
    return Array.isArray(arr) ? arr.map((x) => (x && typeof x === 'object' ? fix(x) : null)).filter((x): x is T => x !== null) : [];
  } catch { return []; }
}

export const fixSynth = (x: Record<string, unknown>): SynthPreset | null =>
  cleanName(x.name) ? { name: cleanName(x.name), group: 'My presets', patch: clampTo<SynthPatch>(SYNTH_SCHEMA, x.patch) } : null;
export const fixFx = (x: Record<string, unknown>): FxPreset | null =>
  cleanName(x.name) ? { name: cleanName(x.name), group: 'My presets', fx: clampTo<FxParams>(FX_SCHEMA, x.fx) } : null;

export const mySynthPresets = () => load(SYN_KEY, fixSynth);
export const myFxPresets = () => load(FX_KEY, fixFx);

function upsert<T extends { name: string }>(key: string, list: T[], item: T) {
  const next = [...list.filter((p) => p.name !== item.name), item].sort((a, b) => a.name.localeCompare(b.name));
  localStorage.setItem(key, JSON.stringify(next));
  return next;
}
export const saveSynthPreset = (p: SynthPreset) => upsert(SYN_KEY, mySynthPresets(), p);
export const saveFxPreset = (p: FxPreset) => upsert(FX_KEY, myFxPresets(), p);
export function deleteMyPreset(kind: 'synth' | 'fx', name: string) {
  const key = kind === 'synth' ? SYN_KEY : FX_KEY;
  const list = (kind === 'synth' ? mySynthPresets() : myFxPresets()) as { name: string }[];
  localStorage.setItem(key, JSON.stringify(list.filter((p) => p.name !== name)));
}
export function renameMyPreset(kind: 'synth' | 'fx', from: string, to: string) {
  const name = cleanName(to);
  if (!name) return;
  const key = kind === 'synth' ? SYN_KEY : FX_KEY;
  const list = (kind === 'synth' ? mySynthPresets() : myFxPresets()) as { name: string }[];
  localStorage.setItem(key, JSON.stringify(list.filter((p) => p.name !== name).map((p) => (p.name === from ? { ...p, name } : p))));
}

/** Shareable preset file: { app, kind, presets[] }. Import clamps every value. */
export function exportPresetFile(kind: 'synth' | 'fx', presets: { name: string }[]): Blob {
  return new Blob([JSON.stringify({ app: 'TrackNest', kind, presets }, null, 2)], { type: 'application/json' });
}
export function importPresetFile(kind: 'synth' | 'fx', text: string): number {
  const data = JSON.parse(text) as { kind?: unknown; presets?: unknown };
  if (data.kind !== kind || !Array.isArray(data.presets)) throw new Error(`Not a TrackNest ${kind === 'synth' ? 'synth' : 'FX'} preset file.`);
  let n = 0;
  for (const raw of data.presets) {
    if (!raw || typeof raw !== 'object') continue;
    if (kind === 'synth') { const p = fixSynth(raw); if (p) { saveSynthPreset(p); n++; } }
    else { const p = fixFx(raw); if (p) { saveFxPreset(p); n++; } }
  }
  return n;
}

export function download(blob: Blob, filename: string) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = filename;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 10_000);
}
