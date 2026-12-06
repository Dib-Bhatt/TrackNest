import { defaultFx, defaultSynth, type FxParams, type SynthPatch } from './params';

export interface SynthPreset { name: string; group: string; patch: SynthPatch }
export interface FxPreset { name: string; group: string; fx: FxParams }

const s = (name: string, group: string, p: Partial<SynthPatch>): SynthPreset => ({ name, group, patch: { ...defaultSynth(), ...p } });
const f = (name: string, group: string, p: FxParams): FxPreset => ({ name, group, fx: { ...defaultFx(), ...p } });

export const SYNTH_PRESETS: SynthPreset[] = [
  s('Init', 'Basic', {}),
  // Leads
  s('Supersaw Anthem', 'Leads', { wave1: 'sawtooth', wave2: 'sawtooth', mix2: 0.6, oct2: 1, fine2: 4, unison: 7, detune: 28, spread: 1, cutoff: 6000, res: 1, envAmt: 0.2, aA: 0.01, aS: 0.8, aR: 0.35, gain: 0.45 }),
  s('Hyperpop Glint', 'Leads', { wave1: 'square', wave2: 'sawtooth', oct2: 1, mix2: 0.5, unison: 3, detune: 14, cutoff: 7000, res: 4, envAmt: 0.3, aA: 0.002, aD: 0.2, aS: 0.6, glide: 0.06, lfoTarget: 'pitch', lfoRate: 6, lfoDepth: 0.15, gain: 0.4 }),
  s('Acid Line', 'Leads', { wave1: 'sawtooth', mix2: 0, cutoff: 350, res: 15, envAmt: 0.75, fA: 0.002, fD: 0.22, fS: 0.05, fR: 0.1, aA: 0.002, aD: 0.3, aS: 0.6, aR: 0.08, glide: 0.08, gain: 0.5 }),
  s('Chip Lead', 'Leads', { wave1: 'square', wave2: 'square', oct2: 1, mix2: 0.25, cutoff: 12000, res: 0, envAmt: 0, aA: 0.001, aD: 0.1, aS: 0.8, aR: 0.05, lfoTarget: 'pitch', lfoRate: 7, lfoDepth: 0.08, gain: 0.35 }),
  // Keys
  s('Dusty EP', 'Keys', { wave1: 'sine', wave2: 'sine', oct2: 1, mix2: 0.15, fm: 1.4, fmRatio: 1, cutoff: 3500, res: 0.5, envAmt: 0.2, aA: 0.003, aD: 1.4, aS: 0.25, aR: 0.6, lfoTarget: 'amp', lfoRate: 4.5, lfoDepth: 0.25, velSens: 0.8, gain: 0.6 }),
  s('Glass Bell FM', 'Keys', { wave1: 'sine', mix2: 0, fm: 3.5, fmRatio: 3.5, cutoff: 12000, res: 0, envAmt: 0, aA: 0.002, aD: 2.4, aS: 0.0, aR: 1.8, gain: 0.5 }),
  s('Wurly Drive', 'Keys', { wave1: 'triangle', wave2: 'square', mix2: 0.25, oct2: 1, fm: 0.8, fmRatio: 1, cutoff: 2800, res: 1.5, envAmt: 0.35, fD: 0.6, fS: 0.2, aA: 0.002, aD: 0.9, aS: 0.35, aR: 0.3, lfoTarget: 'amp', lfoRate: 5.5, lfoDepth: 0.35, velSens: 0.9, gain: 0.55 }),
  s('Drawbar Organ', 'Keys', { wave1: 'sine', wave2: 'sine', oct2: 1, mix2: 0.7, sub: 0.6, cutoff: 9000, res: 0, envAmt: 0, aA: 0.005, aD: 0.05, aS: 1, aR: 0.05, velSens: 0, lfoTarget: 'pitch', lfoRate: 6.5, lfoDepth: 0.05, gain: 0.4 }),
  s('Felt Keys', 'Keys', { wave1: 'triangle', wave2: 'sine', oct2: 1, mix2: 0.3, noise: 0.03, cutoff: 1400, res: 0.3, envAmt: 0.25, fD: 0.8, fS: 0.1, aA: 0.004, aD: 1.8, aS: 0.05, aR: 0.5, velSens: 0.9, gain: 0.65 }),
  // Pads
  s('Vapor Pad', 'Pads', { wave1: 'sawtooth', wave2: 'triangle', mix2: 0.6, oct2: -1, unison: 5, detune: 22, spread: 1, cutoff: 1400, res: 2, envAmt: 0.25, fA: 1.5, fD: 2, fS: 0.5, fR: 2.5, aA: 1.2, aD: 1, aS: 0.85, aR: 2.5, lfoTarget: 'filter', lfoRate: 0.2, lfoDepth: 0.35, velSens: 0.2, gain: 0.45 }),
  s('Choir Air', 'Pads', { wave1: 'triangle', wave2: 'sawtooth', mix2: 0.25, unison: 4, detune: 16, spread: 0.9, noise: 0.08, filterType: 'bandpass', cutoff: 1200, res: 3, envAmt: 0.1, aA: 0.9, aD: 0.8, aS: 0.9, aR: 1.8, lfoTarget: 'pitch', lfoRate: 4.8, lfoDepth: 0.06, gain: 0.6 }),
  s('Analog Strings', 'Pads', { wave1: 'sawtooth', wave2: 'sawtooth', fine2: 9, mix2: 0.8, unison: 3, detune: 10, spread: 0.8, cutoff: 3200, res: 0.6, envAmt: 0.1, aA: 0.45, aD: 0.6, aS: 0.85, aR: 1.1, lfoTarget: 'pitch', lfoRate: 5.2, lfoDepth: 0.05, gain: 0.45 }),
  // Bass
  s('Reese', 'Bass', { wave1: 'sawtooth', wave2: 'sawtooth', oct1: -1, oct2: -1, fine2: 18, mix2: 1, unison: 2, detune: 20, spread: 0.3, cutoff: 700, res: 2, envAmt: 0.1, aA: 0.005, aS: 1, aR: 0.15, lfoTarget: 'filter', lfoRate: 0.4, lfoDepth: 0.3, gain: 0.55 }),
  s('808 Sub', 'Bass', { wave1: 'sine', mix2: 0, oct1: -1, cutoff: 900, res: 0, envAmt: 0, aA: 0.002, aD: 1.6, aS: 0.0, aR: 0.4, glide: 0.05, fm: 0.15, fmRatio: 1, velSens: 0.3, gain: 0.8 }),
  s('Wobble', 'Bass', { wave1: 'sawtooth', wave2: 'square', oct1: -1, oct2: -1, mix2: 0.6, cutoff: 500, res: 9, envAmt: 0, aA: 0.005, aS: 1, aR: 0.1, lfoTarget: 'filter', lfoRate: 3, lfoDepth: 0.9, gain: 0.5 }),
  s('Mono Funk', 'Bass', { wave1: 'square', wave2: 'sawtooth', oct1: -1, oct2: -1, mix2: 0.4, cutoff: 600, res: 6, envAmt: 0.55, fA: 0.002, fD: 0.18, fS: 0.15, aA: 0.002, aD: 0.4, aS: 0.5, aR: 0.08, glide: 0.03, gain: 0.55 }),
  // Plucks
  s('Future Pluck', 'Plucks', { wave1: 'sawtooth', wave2: 'square', oct2: 1, mix2: 0.35, unison: 4, detune: 18, spread: 0.9, cutoff: 900, res: 3, envAmt: 0.65, fA: 0.001, fD: 0.25, fS: 0, fR: 0.2, aA: 0.001, aD: 0.4, aS: 0, aR: 0.3, gain: 0.5 }),
  s('Kalimba', 'Plucks', { wave1: 'sine', mix2: 0, fm: 2.2, fmRatio: 5, cutoff: 6000, envAmt: 0, aA: 0.001, aD: 0.7, aS: 0, aR: 0.5, velSens: 0.8, gain: 0.6 }),
  s('Lo-fi Pluck', 'Plucks', { wave1: 'triangle', wave2: 'square', mix2: 0.2, noise: 0.05, cutoff: 1600, res: 1, envAmt: 0.4, fD: 0.3, fS: 0.05, aA: 0.002, aD: 0.5, aS: 0, aR: 0.25, gain: 0.6 }),
];

export const FX_PRESETS: FxPreset[] = [
  f('Clean', 'Basic', {}),
  // Keyboard
  f('Lo-fi Tape Keys', 'Keyboard FX', { lofi_on: true, lofi_bits: 11, lofi_rate: 2, lofi_wow: 0.55, lofi_tone: 5200, lofi_mix: 1, comp_on: true, comp_thresh: -20, comp_ratio: 3, comp_makeup: 3, reverb_on: true, reverb_type: 'room', reverb_size: 0.5, reverb_mix: 0.22 }),
  f('Rotary Club', 'Keyboard FX', { drive_on: true, drive_type: 'soft', drive_amount: 0.25, drive_tone: 6000, drive_level: 0.8, rotary_on: true, rotary_speed: 'fast', rotary_depth: 0.7, reverb_on: true, reverb_type: 'room', reverb_size: 0.4, reverb_mix: 0.15 }),
  f('Dream Chorus', 'Keyboard FX', { chorus_on: true, chorus_rate: 0.6, chorus_depth: 0.7, chorus_mix: 0.55, delay_on: true, delay_div: '1/4', delay_fb: 0.3, delay_mix: 0.2, reverb_on: true, reverb_type: 'hall', reverb_size: 0.7, reverb_mix: 0.35 }),
  f('Shimmer Wash', 'Keyboard FX', { chorus_on: true, chorus_rate: 0.3, chorus_depth: 0.5, chorus_mix: 0.4, reverb_on: true, reverb_type: 'shimmer', reverb_size: 0.95, reverb_mix: 0.55 }),
  f('Ping-Pong Pluck', 'Keyboard FX', { eq_on: true, eq_high: 3, delay_on: true, delay_div: '1/8.', delay_fb: 0.45, delay_pingpong: true, delay_mix: 0.4, reverb_on: true, reverb_type: 'plate', reverb_size: 0.5, reverb_mix: 0.2 }),
  f('Bitcrush Arcade', 'Keyboard FX', { lofi_on: true, lofi_bits: 5, lofi_rate: 8, lofi_wow: 0, lofi_tone: 12000, lofi_mix: 0.8, delay_on: true, delay_div: '1/16', delay_fb: 0.25, delay_mix: 0.2 }),
  f('Phase Keys', 'Keyboard FX', { phaser_on: true, phaser_rate: 0.35, phaser_depth: 0.8, phaser_fb: 0.55, phaser_mix: 0.5, reverb_on: true, reverb_type: 'plate', reverb_size: 0.5, reverb_mix: 0.2 }),
  f('Filter Sweep', 'Keyboard FX', { filter_on: true, filter_type: 'lowpass', filter_cutoff: 1800, filter_res: 6, filter_lfo: 0.8, filter_rate: 0.25, delay_on: true, delay_div: '1/4.', delay_fb: 0.35, delay_mix: 0.25 }),
  f('Vibe Trem', 'Keyboard FX', { trem_on: true, trem_rate: 5.5, trem_depth: 0.6, trem_pan: true, reverb_on: true, reverb_type: 'room', reverb_size: 0.45, reverb_mix: 0.2 }),
  // Guitar
  f('Shoegaze Wall', 'Guitar', { drive_on: true, drive_type: 'fuzz', drive_amount: 0.7, drive_tone: 4200, drive_level: 0.6, flanger_on: true, flanger_rate: 0.15, flanger_depth: 0.5, flanger_fb: 0.4, flanger_mix: 0.3, delay_on: true, delay_div: '1/4', delay_fb: 0.5, delay_mix: 0.35, reverb_on: true, reverb_type: 'shimmer', reverb_size: 1, reverb_mix: 0.6 }),
  f('Blackgaze Frost', 'Guitar', { eq_on: true, eq_low: -3, eq_high: 4, drive_on: true, drive_type: 'hard', drive_amount: 0.8, drive_tone: 7000, drive_level: 0.55, trem_on: true, trem_rate: 8, trem_depth: 0.3, reverb_on: true, reverb_type: 'hall', reverb_size: 0.95, reverb_mix: 0.55 }),
  f('Midwest Twinkle', 'Guitar', { comp_on: true, comp_thresh: -24, comp_ratio: 4, comp_makeup: 6, eq_on: true, eq_high: 3, chorus_on: true, chorus_rate: 0.5, chorus_depth: 0.3, chorus_mix: 0.25, reverb_on: true, reverb_type: 'plate', reverb_size: 0.45, reverb_mix: 0.25 }),
  f('Math Rock Clean', 'Guitar', { comp_on: true, comp_thresh: -26, comp_ratio: 5, comp_makeup: 7, eq_on: true, eq_low: -2, eq_high: 5, delay_on: true, delay_div: '1/16', delay_fb: 0.2, delay_pingpong: false, delay_mix: 0.18 }),
  f('Crunch Rhythm', 'Guitar', { drive_on: true, drive_type: 'soft', drive_amount: 0.55, drive_tone: 5000, drive_level: 0.7, eq_on: true, eq_mid: 3, reverb_on: true, reverb_type: 'room', reverb_size: 0.35, reverb_mix: 0.15 }),
  // Vocal
  f('Clean Vocal', 'Vocal', { eq_on: true, eq_low: -4, eq_mid: 1, eq_high: 3, comp_on: true, comp_thresh: -22, comp_ratio: 3.5, comp_makeup: 5, reverb_on: true, reverb_type: 'plate', reverb_size: 0.45, reverb_mix: 0.18 }),
  f('Radio Vocal', 'Vocal', { filter_on: true, filter_type: 'bandpass', filter_cutoff: 1500, filter_res: 1.5, drive_on: true, drive_type: 'soft', drive_amount: 0.35, drive_tone: 4500, drive_level: 0.9, comp_on: true, comp_thresh: -20, comp_ratio: 6, comp_makeup: 6 }),
  f('Big Hall Vocal', 'Vocal', { comp_on: true, comp_thresh: -20, comp_ratio: 3, comp_makeup: 4, delay_on: true, delay_div: '1/4', delay_fb: 0.3, delay_mix: 0.2, reverb_on: true, reverb_type: 'hall', reverb_size: 0.8, reverb_mix: 0.35 }),
];
