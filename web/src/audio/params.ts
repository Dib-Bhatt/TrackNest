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

/** FX chain, processing order = module order below (same order as the Android engine, plus the web-only
 * filter and rotary). Keys are `<module>_<param>`; `<module>_on` enables it. Cabinet has no switch: Direct = off. */
export const AMP_MODELS = ['Clean', 'Crunch', 'Lead', 'Bass', 'Chime', 'Plexi', 'Hi-gain', 'Metal', 'Jazz'] as const;
export const CAB_TYPES = ['Direct', '1x12 open', '2x12', '4x12', 'Bass 8x10'] as const;
const pct = (label: string, def = 0.5) => ({ min: 0, max: 1, def, step: 0.01, label });
export const FX_MODULES: { id: string; name: string; fields: Schema }[] = [
  { id: 'gate', name: 'Noise gate', fields: {
    gate_on: { bool: true, def: false }, gate_thresh: { min: -80, max: 0, def: -60, step: 1, label: 'Threshold', unit: 'dB' } } },
  { id: 'wah', name: 'Wah', fields: {
    wah_on: { bool: true, def: false }, wah_mode: { options: ['auto', 'fixed'], def: 'auto', label: 'Mode' },
    wah_sens: pct('Sensitivity (auto)'), wah_pos: pct('Position (fixed)'), wah_q: { min: 1, max: 12, def: 5, step: 0.1, label: 'Q' } } },
  { id: 'comp', name: 'Compressor', fields: {
    comp_on: { bool: true, def: false }, comp_thresh: { min: -60, max: 0, def: -18, step: 1, label: 'Threshold', unit: 'dB' },
    comp_ratio: { min: 1, max: 20, def: 3, step: 0.5, label: 'Ratio' }, comp_makeup: { min: 0, max: 24, def: 0, step: 0.5, label: 'Makeup', unit: 'dB' } } },
  { id: 'boost', name: 'Boost', fields: {
    boost_on: { bool: true, def: false }, boost_db: { min: 0, max: 24, def: 6, step: 0.5, label: 'Gain', unit: 'dB' } } },
  { id: 'od', name: 'Overdrive', fields: { od_on: { bool: true, def: false }, od_drive: pct('Drive'), od_tone: pct('Tone'), od_level: pct('Level') } },
  { id: 'dist', name: 'Distortion', fields: { dist_on: { bool: true, def: false }, dist_drive: pct('Drive'), dist_tone: pct('Tone'), dist_level: pct('Level') } },
  { id: 'fuzz', name: 'Fuzz', fields: {
    fuzz_on: { bool: true, def: false }, fuzz_type: { options: ['silicon', 'germanium', 'octave-up'], def: 'silicon', label: 'Type' },
    fuzz_amount: pct('Fuzz'), fuzz_tone: pct('Tone'), fuzz_level: pct('Level') } },
  { id: 'oct', name: 'Octaver', fields: { oct_on: { bool: true, def: false }, oct_sub: pct('Sub octave'), oct_dry: pct('Dry', 1) } },
  { id: 'amp', name: 'Amp', fields: {
    amp_on: { bool: true, def: false }, amp_model: { options: AMP_MODELS, def: 'Clean', label: 'Model' },
    amp_drive: pct('Drive'), amp_tone: pct('Tone'), amp_level: pct('Level', 0.7) } },
  { id: 'cab', name: 'Cabinet', fields: { cab_type: { options: CAB_TYPES, def: 'Direct', label: 'Speaker' } } },
  { id: 'acoustic', name: 'Acoustic sim', fields: { acoustic_on: { bool: true, def: false }, acoustic_body: pct('Body'), acoustic_bright: pct('Brightness') } },
  { id: 'eq', name: 'EQ', fields: {
    eq_on: { bool: true, def: false }, eq_low: { min: -15, max: 15, def: 0, step: 0.5, label: 'Low', unit: 'dB' },
    eq_mid: { min: -15, max: 15, def: 0, step: 0.5, label: 'Mid', unit: 'dB' }, eq_high: { min: -15, max: 15, def: 0, step: 0.5, label: 'High', unit: 'dB' },
    eq_hpf: { min: 20, max: 400, def: 20, step: 1, label: 'Low cut', unit: 'Hz' } } },
  { id: 'filter', name: 'Filter', fields: {
    filter_on: { bool: true, def: false }, filter_type: { options: ['lowpass', 'highpass', 'bandpass'], def: 'lowpass', label: 'Type' },
    filter_cutoff: { min: 40, max: 18000, def: 3000, step: 1, label: 'Cutoff', unit: 'Hz' }, filter_res: { min: 0, max: 20, def: 1, step: 0.1, label: 'Resonance' },
    filter_lfo: { min: 0, max: 1, def: 0, step: 0.01, label: 'Sweep depth' }, filter_rate: { min: 0.05, max: 10, def: 0.5, step: 0.05, label: 'Sweep rate', unit: 'Hz' } } },
  { id: 'phaser', name: 'Phaser', fields: {
    phaser_on: { bool: true, def: false }, phaser_rate: { min: 0.05, max: 8, def: 0.5, step: 0.05, label: 'Rate', unit: 'Hz' },
    phaser_depth: pct('Depth', 0.7), phaser_fb: { min: 0, max: 0.9, def: 0.5, step: 0.01, label: 'Feedback' }, phaser_mix: pct('Mix') } },
  { id: 'flanger', name: 'Flanger', fields: {
    flanger_on: { bool: true, def: false }, flanger_rate: { min: 0.05, max: 8, def: 0.25, step: 0.05, label: 'Rate', unit: 'Hz' },
    flanger_depth: pct('Depth', 0.6), flanger_fb: { min: -0.9, max: 0.9, def: 0.6, step: 0.01, label: 'Feedback' }, flanger_mix: pct('Mix') } },
  { id: 'trem', name: 'Tremolo / Auto-pan', fields: {
    trem_on: { bool: true, def: false }, trem_shape: { options: ['sine', 'square'], def: 'sine', label: 'Shape' },
    trem_rate: { min: 0.1, max: 16, def: 5, step: 0.1, label: 'Rate', unit: 'Hz' }, trem_depth: pct('Depth'), trem_pan: { bool: true, def: false, label: 'Auto-pan' } } },
  { id: 'vib', name: 'Vibrato', fields: {
    vib_on: { bool: true, def: false }, vib_rate: { min: 0.5, max: 10, def: 5, step: 0.1, label: 'Rate', unit: 'Hz' }, vib_depth: pct('Depth', 0.3) } },
  { id: 'rotary', name: 'Rotary speaker', fields: {
    rotary_on: { bool: true, def: false }, rotary_speed: { options: ['slow', 'fast'], def: 'slow', label: 'Speed' }, rotary_depth: pct('Depth', 0.6) } },
  { id: 'chorus', name: 'Chorus', fields: {
    chorus_on: { bool: true, def: false }, chorus_rate: { min: 0.05, max: 6, def: 0.8, step: 0.05, label: 'Rate', unit: 'Hz' },
    chorus_depth: pct('Depth', 0.4), chorus_mix: pct('Mix', 0.4) } },
  { id: 'lofi', name: 'Lo-fi / Bitcrush', fields: {
    lofi_on: { bool: true, def: false }, lofi_bits: { min: 2, max: 16, def: 10, step: 1, label: 'Bits' },
    lofi_rate: { min: 1, max: 32, def: 2, step: 1, label: 'Downsample' }, lofi_wow: pct('Wow/flutter', 0),
    lofi_tone: { min: 800, max: 16000, def: 16000, step: 10, label: 'Tone', unit: 'Hz' }, lofi_mix: pct('Mix', 1) } },
  { id: 'delay', name: 'Delay', fields: {
    delay_on: { bool: true, def: false }, delay_type: { options: ['digital', 'tape', 'ping-pong'], def: 'digital', label: 'Type' },
    delay_sync: { options: ['free', '1/16', '1/8', '1/8.', '1/4', '1/4.', '1/2'], def: 'free', label: 'Time sync' },
    delay_ms: { min: 20, max: 1500, def: 350, step: 1, label: 'Time (free)', unit: 'ms' },
    delay_fb: { min: 0, max: 0.9, def: 0.3, step: 0.01, label: 'Feedback' }, delay_tone: { min: 500, max: 16000, def: 16000, step: 10, label: 'Tone', unit: 'Hz' },
    delay_mix: pct('Mix', 0.25) } },
  { id: 'reverb', name: 'Reverb', fields: {
    reverb_on: { bool: true, def: false }, reverb_type: { options: ['room', 'hall', 'plate', 'spring', 'shimmer'], def: 'room', label: 'Type' },
    reverb_size: pct('Size'), reverb_mix: pct('Mix', 0.2) } },
];

/** Whole-chain wet/dry (1 = fully processed), like the Android "Blend" knob. */
export const FX_BLEND: Schema = { blend: { min: 0, max: 1, def: 1, step: 0.01, label: 'Blend' } };

export const FX_SCHEMA: Schema = Object.assign({}, FX_BLEND, ...FX_MODULES.map((m) => m.fields));
export type FxParams = Record<string, number | string | boolean>;

export const defaultSynth = (): SynthPatch => defaults(SYNTH_SCHEMA) as unknown as SynthPatch;
export const defaultFx = (): FxParams => defaults(FX_SCHEMA);

/** "C", "L 30", "R 40" for a pan value in -1..1. */
export function panLabel(p: number): string {
  const n = Math.round(p * 100);
  return n === 0 ? 'C' : n < 0 ? `L ${-n}` : `R ${n}`;
}
