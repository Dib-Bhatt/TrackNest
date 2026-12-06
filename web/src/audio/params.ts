// Parameter schemas for synth patches and FX chains. Every value that comes from storage or an
// imported preset file goes through `clampTo`, so a hand-edited JSON can never push a node out of range.

type Num = { min: number; max: number; def: number; step?: number; label?: string; unit?: string };
type Opt = { options: readonly string[]; def: string; label?: string };
type Bool = { bool: true; def: boolean; label?: string };
export type Field = Num | Opt | Bool;
export type Schema = Record<string, Field>;

export const isNum = (f: Field): f is Num => 'min' in f;
export const isOpt = (f: Field): f is Opt => 'options' in f;

export function defaults(schema: Schema): Record<string, number | string | boolean> {
  const out: Record<string, number | string | boolean> = {};
  for (const [k, f] of Object.entries(schema)) out[k] = f.def;
  return out;
}

/** Copies only known keys, coerces types and clamps numbers; unknown or bad values fall back to defaults. */
export function clampTo<T>(schema: Schema, raw: unknown): T {
  const src = (raw && typeof raw === 'object' ? raw : {}) as Record<string, unknown>;
  const out: Record<string, unknown> = {};
  for (const [k, f] of Object.entries(schema)) {
    const v = src[k];
    if (isNum(f)) out[k] = typeof v === 'number' && Number.isFinite(v) ? Math.min(f.max, Math.max(f.min, v)) : f.def;
    else if (isOpt(f)) out[k] = typeof v === 'string' && f.options.includes(v) ? v : f.def;
    else out[k] = typeof v === 'boolean' ? v : f.def;
  }
  return out as T;
}

const WAVES = ['sine', 'triangle', 'sawtooth', 'square'] as const;

export const SYNTH_SCHEMA = {
  wave1: { options: WAVES, def: 'sawtooth', label: 'Osc 1' },
  oct1: { min: -2, max: 2, def: 0, step: 1, label: 'Oct 1' },
  wave2: { options: WAVES, def: 'square', label: 'Osc 2' },
  oct2: { min: -2, max: 2, def: 0, step: 1, label: 'Oct 2' },
  semi2: { min: -12, max: 12, def: 0, step: 1, label: 'Semi 2' },
  fine2: { min: -50, max: 50, def: 7, step: 1, label: 'Fine 2', unit: 'ct' },
  mix2: { min: 0, max: 1, def: 0.4, step: 0.01, label: 'Osc 2 level' },
  unison: { min: 1, max: 7, def: 1, step: 1, label: 'Unison' },
  detune: { min: 0, max: 60, def: 12, step: 1, label: 'Detune', unit: 'ct' },
  spread: { min: 0, max: 1, def: 0.6, step: 0.01, label: 'Stereo spread' },
  sub: { min: 0, max: 1, def: 0, step: 0.01, label: 'Sub' },
  noise: { min: 0, max: 1, def: 0, step: 0.01, label: 'Noise' },
  fm: { min: 0, max: 10, def: 0, step: 0.05, label: 'FM amount' },
  fmRatio: { min: 0.5, max: 8, def: 2, step: 0.5, label: 'FM ratio' },
  filterType: { options: ['lowpass', 'highpass', 'bandpass'], def: 'lowpass', label: 'Filter' },
  cutoff: { min: 40, max: 18000, def: 2400, step: 1, label: 'Cutoff', unit: 'Hz' },
  res: { min: 0, max: 20, def: 2, step: 0.1, label: 'Resonance' },
  envAmt: { min: -1, max: 1, def: 0.3, step: 0.01, label: 'Filter env' },
  fA: { min: 0.001, max: 4, def: 0.01, step: 0.001, label: 'F attack', unit: 's' },
  fD: { min: 0.01, max: 4, def: 0.4, step: 0.01, label: 'F decay', unit: 's' },
  fS: { min: 0, max: 1, def: 0.3, step: 0.01, label: 'F sustain' },
  fR: { min: 0.01, max: 6, def: 0.4, step: 0.01, label: 'F release', unit: 's' },
  aA: { min: 0.001, max: 4, def: 0.005, step: 0.001, label: 'Attack', unit: 's' },
  aD: { min: 0.01, max: 4, def: 0.3, step: 0.01, label: 'Decay', unit: 's' },
  aS: { min: 0, max: 1, def: 0.7, step: 0.01, label: 'Sustain' },
  aR: { min: 0.01, max: 8, def: 0.3, step: 0.01, label: 'Release', unit: 's' },
  lfoTarget: { options: ['off', 'pitch', 'filter', 'amp'], def: 'off', label: 'LFO to' },
  lfoRate: { min: 0.05, max: 20, def: 5, step: 0.05, label: 'LFO rate', unit: 'Hz' },
  lfoDepth: { min: 0, max: 1, def: 0.2, step: 0.01, label: 'LFO depth' },
  glide: { min: 0, max: 1, def: 0, step: 0.01, label: 'Glide', unit: 's' },
  velSens: { min: 0, max: 1, def: 0.6, step: 0.01, label: 'Velocity' },
  gain: { min: 0, max: 1, def: 0.5, step: 0.01, label: 'Volume' },
} satisfies Schema;

type Wave = (typeof WAVES)[number];
export interface SynthPatch {
  wave1: Wave; oct1: number; wave2: Wave; oct2: number; semi2: number; fine2: number; mix2: number;
  unison: number; detune: number; spread: number; sub: number; noise: number; fm: number; fmRatio: number;
  filterType: 'lowpass' | 'highpass' | 'bandpass'; cutoff: number; res: number; envAmt: number;
  fA: number; fD: number; fS: number; fR: number; aA: number; aD: number; aS: number; aR: number;
  lfoTarget: 'off' | 'pitch' | 'filter' | 'amp'; lfoRate: number; lfoDepth: number;
  glide: number; velSens: number; gain: number;
}

/** FX chain, processing order = module order below. Keys are `<module>_<param>`; `<module>_on` enables it. */
export const FX_MODULES: { id: string; name: string; fields: Schema }[] = [
  { id: 'eq', name: 'EQ', fields: {
    eq_on: { bool: true, def: false }, eq_low: { min: -15, max: 15, def: 0, step: 0.5, label: 'Low', unit: 'dB' },
    eq_mid: { min: -15, max: 15, def: 0, step: 0.5, label: 'Mid', unit: 'dB' }, eq_high: { min: -15, max: 15, def: 0, step: 0.5, label: 'High', unit: 'dB' } } },
  { id: 'comp', name: 'Compressor', fields: {
    comp_on: { bool: true, def: false }, comp_thresh: { min: -60, max: 0, def: -18, step: 1, label: 'Threshold', unit: 'dB' },
    comp_ratio: { min: 1, max: 20, def: 4, step: 0.5, label: 'Ratio' }, comp_makeup: { min: 0, max: 18, def: 4, step: 0.5, label: 'Makeup', unit: 'dB' } } },
  { id: 'drive', name: 'Drive', fields: {
    drive_on: { bool: true, def: false }, drive_type: { options: ['soft', 'hard', 'fuzz'], def: 'soft', label: 'Type' },
    drive_amount: { min: 0, max: 1, def: 0.4, step: 0.01, label: 'Amount' }, drive_tone: { min: 500, max: 12000, def: 5000, step: 10, label: 'Tone', unit: 'Hz' },
    drive_level: { min: 0, max: 1.5, def: 0.7, step: 0.01, label: 'Level' } } },
  { id: 'lofi', name: 'Lo-fi / Bitcrush', fields: {
    lofi_on: { bool: true, def: false }, lofi_bits: { min: 2, max: 16, def: 10, step: 1, label: 'Bits' },
    lofi_rate: { min: 1, max: 32, def: 2, step: 1, label: 'Downsample' }, lofi_wow: { min: 0, max: 1, def: 0.3, step: 0.01, label: 'Wow/flutter' },
    lofi_tone: { min: 800, max: 16000, def: 7000, step: 10, label: 'Tone', unit: 'Hz' }, lofi_mix: { min: 0, max: 1, def: 1, step: 0.01, label: 'Mix' } } },
  { id: 'filter', name: 'Filter', fields: {
    filter_on: { bool: true, def: false }, filter_type: { options: ['lowpass', 'highpass', 'bandpass'], def: 'lowpass', label: 'Type' },
    filter_cutoff: { min: 40, max: 18000, def: 3000, step: 1, label: 'Cutoff', unit: 'Hz' }, filter_res: { min: 0, max: 20, def: 1, step: 0.1, label: 'Resonance' },
    filter_lfo: { min: 0, max: 1, def: 0, step: 0.01, label: 'Sweep depth' }, filter_rate: { min: 0.05, max: 10, def: 0.5, step: 0.05, label: 'Sweep rate', unit: 'Hz' } } },
  { id: 'phaser', name: 'Phaser', fields: {
    phaser_on: { bool: true, def: false }, phaser_rate: { min: 0.05, max: 8, def: 0.5, step: 0.05, label: 'Rate', unit: 'Hz' },
    phaser_depth: { min: 0, max: 1, def: 0.7, step: 0.01, label: 'Depth' }, phaser_fb: { min: 0, max: 0.9, def: 0.5, step: 0.01, label: 'Feedback' },
    phaser_mix: { min: 0, max: 1, def: 0.5, step: 0.01, label: 'Mix' } } },
  { id: 'flanger', name: 'Flanger', fields: {
    flanger_on: { bool: true, def: false }, flanger_rate: { min: 0.05, max: 5, def: 0.25, step: 0.05, label: 'Rate', unit: 'Hz' },
    flanger_depth: { min: 0, max: 1, def: 0.6, step: 0.01, label: 'Depth' }, flanger_fb: { min: 0, max: 0.9, def: 0.6, step: 0.01, label: 'Feedback' },
    flanger_mix: { min: 0, max: 1, def: 0.5, step: 0.01, label: 'Mix' } } },
  { id: 'chorus', name: 'Chorus', fields: {
    chorus_on: { bool: true, def: false }, chorus_rate: { min: 0.05, max: 6, def: 0.8, step: 0.05, label: 'Rate', unit: 'Hz' },
    chorus_depth: { min: 0, max: 1, def: 0.5, step: 0.01, label: 'Depth' }, chorus_mix: { min: 0, max: 1, def: 0.5, step: 0.01, label: 'Mix' } } },
  { id: 'trem', name: 'Tremolo / Auto-pan', fields: {
    trem_on: { bool: true, def: false }, trem_rate: { min: 0.1, max: 16, def: 5, step: 0.1, label: 'Rate', unit: 'Hz' },
    trem_depth: { min: 0, max: 1, def: 0.5, step: 0.01, label: 'Depth' }, trem_pan: { bool: true, def: false, label: 'Auto-pan' } } },
  { id: 'rotary', name: 'Rotary speaker', fields: {
    rotary_on: { bool: true, def: false }, rotary_speed: { options: ['slow', 'fast'], def: 'slow', label: 'Speed' },
    rotary_depth: { min: 0, max: 1, def: 0.6, step: 0.01, label: 'Depth' } } },
  { id: 'delay', name: 'Delay', fields: {
    delay_on: { bool: true, def: false }, delay_div: { options: ['1/16', '1/8', '1/8.', '1/4', '1/4.', '1/2'], def: '1/8.', label: 'Time (synced)' },
    delay_fb: { min: 0, max: 0.9, def: 0.35, step: 0.01, label: 'Feedback' }, delay_tone: { min: 500, max: 16000, def: 6000, step: 10, label: 'Tone', unit: 'Hz' },
    delay_mix: { min: 0, max: 1, def: 0.3, step: 0.01, label: 'Mix' }, delay_pingpong: { bool: true, def: true, label: 'Ping-pong' } } },
  { id: 'reverb', name: 'Reverb', fields: {
    reverb_on: { bool: true, def: false }, reverb_type: { options: ['room', 'plate', 'hall', 'shimmer'], def: 'plate', label: 'Type' },
    reverb_size: { min: 0.2, max: 1, def: 0.6, step: 0.01, label: 'Size' }, reverb_mix: { min: 0, max: 1, def: 0.3, step: 0.01, label: 'Mix' } } },
];

export const FX_SCHEMA: Schema = Object.assign({}, ...FX_MODULES.map((m) => m.fields));
export type FxParams = Record<string, number | string | boolean>;

export const defaultSynth = (): SynthPatch => defaults(SYNTH_SCHEMA) as unknown as SynthPatch;
export const defaultFx = (): FxParams => defaults(FX_SCHEMA);

/** "C", "L 30", "R 40" for a pan value in -1..1. */
export function panLabel(p: number): string {
  const n = Math.round(p * 100);
  return n === 0 ? 'C' : n < 0 ? `L ${-n}` : `R ${n}`;
}
