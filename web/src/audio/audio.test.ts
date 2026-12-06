import { describe, expect, it } from 'vitest';
import { notesInWindow, type NoteClip } from '../model';
import { panMatrix } from './engine';
import { clampTo, FX_SCHEMA, panLabel, SYNTH_SCHEMA, type SynthPatch } from './params';
import { FX_PRESETS, SYNTH_PRESETS } from './presets';
import { envValueAt } from './synth';
import { detectPitch, noteFor } from './tuner';
import { fxTail } from './fx';
import { DEFAULT_FX, fxPreset } from './presets';
import { encodeWav } from './wav';

describe('wav', () => {
  it('writes a valid 16-bit stereo header and clipped samples', () => {
    const buf = encodeWav([new Float32Array([0, 1, 2]), new Float32Array([0, -1, -2])], 48000, 16);
    const v = new DataView(buf);
    expect(String.fromCharCode(...new Uint8Array(buf, 0, 4))).toBe('RIFF');
    expect(v.getUint16(22, true)).toBe(2);
    expect(v.getUint32(24, true)).toBe(48000);
    expect(v.getUint32(40, true)).toBe(3 * 2 * 2);
    expect(v.getInt16(44 + 4, true)).toBe(32767); // frame 1 left
    expect(v.getInt16(44 + 10, true)).toBe(-32767); // frame 2 right, clipped
  });
  it('writes 24-bit samples little-endian', () => {
    const buf = encodeWav([new Float32Array([0.5])], 44100, 24);
    const b = new Uint8Array(buf, 44, 3);
    expect(b[0] | (b[1] << 8) | (b[2] << 16)).toBe(Math.round(0.5 * 8388607));
  });
});

describe('preset clamping', () => {
  it('clamps numbers, rejects bad enums and drops unknown keys', () => {
    const p = clampTo<SynthPatch & { evil?: string }>(SYNTH_SCHEMA, { cutoff: 1e9, res: -4, wave1: 'laser', unison: 3, evil: 'x' });
    expect(p.cutoff).toBe(18000);
    expect(p.res).toBe(0);
    expect(p.wave1).toBe('sawtooth');
    expect(p.unison).toBe(3);
    expect(p.evil).toBeUndefined();
  });
  it('survives junk input', () => {
    expect(clampTo<SynthPatch>(SYNTH_SCHEMA, 'junk').gain).toBe(0.5);
    expect(clampTo<Record<string, unknown>>(FX_SCHEMA, null).reverb_on).toBe(false);
  });
  it('every built-in preset is already in range', () => {
    for (const p of SYNTH_PRESETS) expect(clampTo(SYNTH_SCHEMA, p.patch), p.name).toEqual(p.patch);
    for (const p of FX_PRESETS) expect(clampTo(FX_SCHEMA, p.fx), p.name).toEqual(p.fx);
  });
});

describe('envelope', () => {
  it('rises, decays to sustain and holds', () => {
    expect(envValueAt(0.05, 0.1, 0.2, 0.5, 1)).toBeCloseTo(0.5);
    expect(envValueAt(0.2, 0.1, 0.2, 0.5, 1)).toBeCloseTo(0.75);
    expect(envValueAt(5, 0.1, 0.2, 0.5, 1)).toBeCloseTo(0.5);
    expect(envValueAt(5, 0.1, 0.2, 0.5, 2000, 1000)).toBeCloseTo(1500); // filter env with base cutoff
  });
});

describe('note scheduling', () => {
  const clip: NoteClip = { id: 'c', kind: 'notes', start: 10, length: 2, notes: [
    { t: 0, d: 0.5, n: 60, v: 1 }, { t: 0.25, d: 0.5, n: 64, v: 1 }, { t: 1.8, d: 1, n: 67, v: 1 }, { t: 2.5, d: 1, n: 72, v: 1 },
  ] };
  it('returns overlapping notes in absolute time and trims at the clip end', () => {
    const all = notesInWindow(clip, 0, Infinity);
    expect(all.map((n) => n.n)).toEqual([60, 64, 67]);
    expect(all[1].t).toBe(10.25);
    expect(all[2].d).toBeCloseTo(0.2);
  });
  it('windows are half-open so look-ahead never schedules a note twice', () => {
    const a = notesInWindow(clip, 10, 10.25), b = notesInWindow(clip, 10.25, 11);
    expect(a.map((n) => n.n)).toEqual([60]);
    expect(b.map((n) => n.n)).toEqual([64]);
  });
});

describe('pan law (matches Android)', () => {
  const apply = (p: number, L: number, R: number) => { const [ll, rl, lr, rr] = panMatrix(p); return [ll * L + rl * R, lr * L + rr * R]; };
  it('centre is unity for mono and transparent for stereo', () => {
    expect(apply(0, 1, 1).map((x) => +x.toFixed(6))).toEqual([1, 1]);
    expect(apply(0, 0.3, -0.7).map((x) => +x.toFixed(6))).toEqual([0.3, -0.7]);
  });
  it('hard right sends mono fully right at +3 dB', () => {
    const [l, r] = apply(1, 1, 1);
    expect(l).toBeCloseTo(0); expect(r).toBeCloseTo(Math.SQRT2);
  });
  it('mono is equal-power across the range', () => {
    for (const p of [-0.6, 0.25, 0.9]) { const [l, r] = apply(p, 1, 1); expect(l * l + r * r).toBeCloseTo(2); }
  });
  it('a hard-panned stereo echo keeps energy on the far side', () => {
    const [l] = apply(1, 1, 0); // left-only ping-pong repeat, track panned hard right
    expect(Math.abs(l)).toBeGreaterThan(0.2);
  });
});

describe('pan label', () => {
  it('formats like the Android app', () => {
    expect(panLabel(0)).toBe('C');
    expect(panLabel(-0.3)).toBe('L 30');
    expect(panLabel(0.4)).toBe('R 40');
    expect(panLabel(0.004)).toBe('C');
  });
});

describe('tone library (ported from Android)', () => {
  it('ships every Android category with unique names', () => {
    const groups = new Set(FX_PRESETS.map((p) => p.group));
    for (const g of ['Guitar', 'Bass', 'Vocal', 'Acoustic', 'Keyboard FX']) expect(groups.has(g), g).toBe(true);
    expect(FX_PRESETS.filter((p) => p.group === 'Guitar').length).toBe(61);
    expect(new Set(FX_PRESETS.filter((p) => p.group === 'Guitar').map((p) => p.genre)).size).toBe(18);
    expect(new Set(FX_PRESETS.map((p) => p.name)).size).toBe(FX_PRESETS.length);
  });
  it('maps helper args to the right modules', () => {
    const t = fxPreset('Glass Clean')!.fx;
    expect([t.amp_on, t.amp_model, t.cab_type, t.reverb_type, t.comp_makeup]).toEqual([true, 'Clean', '2x12', 'plate', 2]);
    expect(fxPreset('Dub Echo')!.fx).toMatchObject({ delay_type: 'tape', delay_sync: 'free', delay_ms: 560 });
  });
  it('has a default tone for every track kind', () => {
    for (const k of ['voice', 'guitar', 'bass', 'synth', 'audio']) expect(fxPreset(DEFAULT_FX[k]), k).toBeTruthy();
  });
  it('export tail covers long delays', () => {
    expect(fxTail(fxPreset('Dub Echo')!.fx, 100)).toBeGreaterThan(5);
  });
});

describe('tuner', () => {
  it('names notes and cents like the Android tuner', () => {
    expect(noteFor(440)).toEqual({ name: 'A', octave: 4, cents: 0 });
    const e = noteFor(82.41);
    expect([e.name, e.octave, Math.round(e.cents)]).toEqual(['E', 2, 0]);
    expect(Math.round(noteFor(445).cents)).toBe(20);
  });
  it('detects the pitch of a plucked string and ignores silence', () => {
    const rate = 48000, x = new Float32Array(4096);
    for (let i = 0; i < x.length; i++) x[i] = 0.5 * Math.sin((2 * Math.PI * 110 * i) / rate) + 0.2 * Math.sin((2 * Math.PI * 220 * i) / rate);
    expect(detectPitch(x, rate)).toBeCloseTo(110, 0);
    expect(detectPitch(new Float32Array(4096), rate)).toBe(0);
  });
});
