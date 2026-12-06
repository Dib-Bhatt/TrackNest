import { AMP_MODELS, CAB_TYPES, defaultFx, defaultSynth, type FxParams, type SynthPatch } from './params';

export interface SynthPreset { name: string; group: string; patch: SynthPatch }
/** group: Guitar / Bass / Vocal / Acoustic / Keyboard FX (or "My presets"); genre: guitar style chip. */
export interface FxPreset { name: string; group: string; genre?: string; fx: FxParams }

const s = (name: string, group: string, p: Partial<SynthPatch>): SynthPreset => ({ name, group, patch: { ...defaultSynth(), ...p } });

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

// ---- FX tones. Module helpers mirror the Android preset tables, so both apps ship the same tones. ----
type Mod = FxParams;
const gate = (th: number): Mod => ({ gate_on: true, gate_thresh: th });
const comp = (th: number, ratio: number, makeup = 0): Mod => ({ comp_on: true, comp_thresh: th, comp_ratio: ratio, comp_makeup: makeup });
const eq = (low = 0, mid = 0, high = 0, hpf = 20): Mod => ({ eq_on: true, eq_low: low, eq_mid: mid, eq_high: high, eq_hpf: hpf });
const amp = (type: number, drive: number, tone = 0.5, cab = 0, level = 0.7): Mod =>
  ({ amp_on: true, amp_model: AMP_MODELS[type], amp_drive: drive, amp_tone: tone, amp_level: level, cab_type: CAB_TYPES[cab] });
const boost = (db: number): Mod => ({ boost_on: true, boost_db: db });
const od = (drive: number, tone = 0.5, level = 0.6): Mod => ({ od_on: true, od_drive: drive, od_tone: tone, od_level: level });
const dist = (drive: number, tone = 0.5, level = 0.5): Mod => ({ dist_on: true, dist_drive: drive, dist_tone: tone, dist_level: level });
const FUZZ = ['silicon', 'germanium', 'octave-up'];
const fuzz = (type: number, amt: number, tone = 0.5, level = 0.5): Mod => ({ fuzz_on: true, fuzz_type: FUZZ[type], fuzz_amount: amt, fuzz_tone: tone, fuzz_level: level });
const oct = (sub: number, dry: number): Mod => ({ oct_on: true, oct_sub: sub, oct_dry: dry });
const wahAuto = (sens: number, q = 5): Mod => ({ wah_on: true, wah_mode: 'auto', wah_sens: sens, wah_q: q });
const chorus = (rate: number, depth: number, mix: number): Mod => ({ chorus_on: true, chorus_rate: rate, chorus_depth: depth, chorus_mix: mix });
const phaser = (rate: number, depth: number, fb: number): Mod => ({ phaser_on: true, phaser_rate: rate, phaser_depth: depth, phaser_fb: fb });
const flanger = (rate: number, depth: number, fb: number, mix: number): Mod => ({ flanger_on: true, flanger_rate: rate, flanger_depth: depth, flanger_fb: fb, flanger_mix: mix });
const trem = (rate: number, depth: number, square = false): Mod => ({ trem_on: true, trem_rate: rate, trem_depth: depth, trem_shape: square ? 'square' : 'sine' });
const vib = (rate: number, depth: number): Mod => ({ vib_on: true, vib_rate: rate, vib_depth: depth });
const lofi = (bits: number, reduce: number, mix: number): Mod => ({ lofi_on: true, lofi_bits: bits, lofi_rate: reduce, lofi_mix: mix });
const acoustic = (body: number, bright: number): Mod => ({ acoustic_on: true, acoustic_body: body, acoustic_bright: bright });
const DELAY = ['digital', 'tape', 'ping-pong'];
/** type: 0 digital, 1 tape, 2 ping-pong; free time in ms. */
const delay = (type: number, ms: number, fb: number, mix: number): Mod => ({ delay_on: true, delay_type: DELAY[type], delay_sync: 'free', delay_ms: ms, delay_fb: fb, delay_mix: mix });
const REVERB = ['room', 'hall', 'plate', 'spring'];
/** type: 0 room, 1 hall, 2 plate, 3 spring. */
const reverb = (type: number, size: number, mix: number): Mod => ({ reverb_on: true, reverb_type: REVERB[type], reverb_size: size, reverb_mix: mix });

const g = (name: string, genre: string, ...mods: Mod[]): FxPreset => ({ name, group: 'Guitar', genre, fx: Object.assign(defaultFx(), ...mods) });
const c = (name: string, group: string, ...mods: Mod[]): FxPreset => ({ name, group, fx: Object.assign(defaultFx(), ...mods) });

export const FX_PRESETS: FxPreset[] = [
  // Clean / Funk
  g("Glass Clean", "Clean/Funk", comp(-20, 3, 2), amp(0, .25, .55, 2), reverb(2, .4, .16)),
  g("Funk Snap", "Clean/Funk", comp(-24, 6, 4), eq(-2, 1, 4, 80), wahAuto(.65, 4), amp(0, .3, .6, 1), reverb(0, .25, .08)),
  g("Studio Sparkle", "Clean/Funk", comp(-18, 2.5, 1), amp(4, .2, .6, 2), chorus(.6, .3, .3), reverb(2, .5, .2)),
  g("Dry", "Clean/Funk"),
  // Blues
  g("Warm Porch", "Blues", comp(-20, 3, 2), amp(1, .35, .45, 1), reverb(3, .45, .22)),
  g("Smoky Roadhouse", "Blues", od(.4, .45, .6), amp(1, .45, .5, 2), delay(1, 120, .15, .2), reverb(3, .4, .15)),
  g("Slow Burn Lead", "Blues", boost(5), od(.5, .5, .55), amp(2, .5, .5, 2), delay(1, 380, .3, .22), reverb(1, .55, .22)),
  // Classic rock
  g("Plexi Stack", "Classic Rock", amp(5, .6, .55, 3), reverb(0, .3, .1)),
  g("Stack Thunder", "Classic Rock", gate(-58), boost(4), amp(5, .75, .55, 3), eq(1, 2, 0), reverb(0, .35, .12)),
  g("Arena Gold", "Classic Rock", od(.35, .55, .55), amp(5, .65, .6, 3), delay(0, 420, .3, .2), reverb(2, .55, .2)),
  // Indie / Brit
  g("Chime Street", "Indie/Brit", comp(-20, 3, 2), amp(4, .4, .6, 2), reverb(2, .45, .18)),
  g("Brit Jangle", "Indie/Brit", comp(-22, 4, 3), amp(4, .55, .65, 2), delay(1, 360, .3, .22), reverb(2, .4, .15)),
  g("Shimmer Pop", "Indie/Brit", od(.25, .55, .55), amp(4, .4, .6, 2), chorus(.7, .4, .35), reverb(1, .6, .25)),
  // Hard rock
  g("Iron Roar", "Hard Rock", gate(-55), amp(5, .85, .5, 3), eq(1, 2, 1, 70), reverb(0, .25, .08)),
  g("Hot Wire", "Hard Rock", gate(-55), boost(6), dist(.45, .55, .5), amp(1, .6, .55, 3), reverb(0, .3, .1)),
  g("Highway Fire", "Hard Rock", gate(-52), od(.5, .55, .6), amp(6, .65, .55, 3), delay(0, 300, .25, .18), reverb(2, .4, .12)),
  // Metal
  g("Forge Rhythm", "Metal", gate(-48), boost(8), amp(7, .85, .5, 3), eq(-2, 3, 2, 90)),
  g("Blackened Gate", "Metal", gate(-42), dist(.55, .5, .45), amp(7, .9, .45, 3), eq(-3, 4, 1, 110)),
  g("Molten Lead", "Metal", gate(-50), boost(6), amp(6, .85, .55, 3), eq(0, 2, 2, 70), delay(0, 380, .3, .22), reverb(1, .5, .18)),
  // Djent
  g("Tight Piston", "Djent", gate(-40), boost(10), amp(7, .8, .55, 3), eq(-3, 4, 2, 120)),
  g("Chug Machine", "Djent", gate(-38), od(.4, .5, .7), boost(8), amp(7, .95, .5, 3), eq(-4, 3, 3, 130)),
  g("Polyrhythm Clean", "Djent", comp(-22, 4, 3), amp(0, .2, .6, 2), delay(2, 320, .4, .28), reverb(2, .6, .22)),
  // Punk
  g("Three Chord Rush", "Punk", comp(-18, 3, 1), amp(1, .75, .6, 3), reverb(0, .2, .05)),
  g("Garage Buzz", "Punk", dist(.6, .55, .5), amp(1, .5, .6, 1), reverb(0, .25, .08)),
  g("Street Static", "Punk", gate(-55), dist(.75, .6, .5), amp(5, .55, .6, 3), eq(0, 2, 2, 80)),
  // Grunge / fuzz
  g("Sludge Wall", "Grunge/Fuzz", fuzz(0, .8, .45, .5), amp(5, .6, .45, 3), eq(2, -2, 0, 60)),
  g("Velvet Fuzz", "Grunge/Fuzz", fuzz(1, .6, .5, .55), amp(1, .4, .5, 2), reverb(3, .45, .2)),
  g("Octave Rumble", "Grunge/Fuzz", fuzz(2, .7, .55, .5), amp(2, .5, .5, 3), reverb(0, .3, .1)),
  // Shoegaze / ambient
  g("Wash Cathedral", "Shoegaze/Ambient", fuzz(0, .55, .5, .5), amp(0, .4, .5, 2), chorus(.5, .5, .45), delay(1, 520, .5, .4), reverb(1, .9, .45)),
  g("Drift Veil", "Shoegaze/Ambient", amp(0, .2, .5, 2), phaser(.2, .6, .4), delay(2, 600, .5, .35), reverb(1, .85, .5)),
  g("Haze Bloom", "Shoegaze/Ambient", fuzz(1, .6, .45, .5), amp(4, .35, .5, 2), flanger(.15, .6, .5, .4), vib(4, .15), reverb(1, .9, .5)),
  // Modern shoegaze
  g("Wall of Glass", "Shoegaze/Ambient", fuzz(0, .7, .55, .5), amp(4, .45, .55, 2), vib(5, .2), delay(1, 460, .55, .4), reverb(1, .95, .55)),
  g("Pedalboard Bloom", "Shoegaze/Ambient", comp(-22, 3, 2), od(.45, .5, .55), fuzz(1, .5, .5, .45), amp(0, .35, .5, 2), chorus(.4, .6, .5), delay(2, 540, .5, .35), reverb(1, .9, .5)),
  g("Reverse Tide", "Shoegaze/Ambient", amp(0, .25, .45, 2), trem(3, .35), flanger(.08, .7, .55, .35), delay(1, 700, .65, .45), reverb(1, .95, .6)),
  // Blackgaze
  g("Frostbloom", "Blackgaze", gate(-48), boost(6), amp(6, .85, .65, 3), eq(-2, -1, 4, 110), delay(0, 380, .3, .2), reverb(1, .9, .45)),
  g("Ash Choir", "Blackgaze", gate(-50), dist(.7, .65, .5), amp(6, .75, .7, 3), chorus(.3, .4, .3), reverb(1, .95, .5)),
  g("Dawn Tremolo", "Blackgaze", gate(-46), od(.5, .6, .6), amp(7, .8, .6, 3), eq(-3, 0, 3, 120), delay(1, 420, .4, .3), reverb(1, .9, .5)),
  g("Silver Cascade Clean", "Blackgaze", comp(-20, 3, 2), amp(0, .2, .6, 2), chorus(.5, .45, .4), delay(2, 480, .5, .35), reverb(1, .95, .55)),
  // Midwest emo
  g("Twinkle Porch", "Midwest Emo", comp(-24, 4, 3), eq(-1, 0, 3, 90), amp(4, .2, .65, 2), chorus(.6, .2, .15), reverb(2, .5, .2)),
  g("Basement Show", "Midwest Emo", od(.35, .55, .6), amp(4, .55, .6, 2), reverb(0, .35, .12)),
  g("Slapback Diary", "Midwest Emo", comp(-22, 3, 2), amp(0, .3, .6, 1), delay(0, 110, .1, .25), reverb(2, .4, .15)),
  g("Open-Tuning Shimmer", "Midwest Emo", comp(-24, 3, 3), amp(0, .2, .7, 2), chorus(.8, .3, .25), delay(1, 380, .35, .25), reverb(1, .7, .3)),
  // Math rock
  g("Tap Clean", "Math Rock", comp(-26, 6, 5), eq(-2, 1, 4, 100), amp(0, .15, .7, 2), delay(0, 180, .15, .15), reverb(0, .25, .08)),
  g("Odd Meter Crunch", "Math Rock", gate(-58), comp(-22, 3, 2), od(.4, .6, .6), amp(4, .5, .6, 2), reverb(0, .3, .1)),
  g("Octave Spiral", "Math Rock", comp(-24, 4, 3), oct(.4, .8), amp(0, .3, .65, 2), delay(2, 260, .3, .25), reverb(2, .4, .15)),
  g("Glass Arpeggio", "Math Rock", comp(-26, 5, 4), eq(0, -1, 5, 120), amp(4, .2, .7, 1), phaser(.5, .3, .2), delay(0, 300, .25, .2), reverb(2, .45, .15)),
  // Jazz
  g("Hollow Body Mellow", "Jazz", amp(8, .15, .35, 1), eq(2, 0, -4), reverb(0, .3, .12)),
  g("Smooth Velvet", "Jazz", comp(-22, 3, 2), amp(8, .2, .4, 1), chorus(.4, .2, .2), reverb(2, .45, .18)),
  g("Bebop Dry", "Jazz", amp(8, .1, .4, 1), eq(1, 1, -3, 60)),
  // Country
  g("Twang Spark", "Country", comp(-18, 5, 3), eq(-1, 0, 3, 90), amp(0, .35, .75, 1), delay(0, 110, .1, .2), reverb(3, .35, .16)),
  g("Nashville Sparkle", "Country", comp(-20, 4, 2), amp(4, .3, .65, 2), chorus(.5, .25, .25), reverb(2, .45, .18)),
  g("Barnyard Crunch", "Country", od(.3, .6, .55), amp(1, .4, .6, 1), delay(0, 100, .1, .18), reverb(3, .4, .15)),
  // Surf
  g("Tide Spring", "Surf", amp(0, .35, .6, 1), trem(5, .4), reverb(3, .8, .45)),
  g("Reef Shiver", "Surf", comp(-20, 3, 1), amp(0, .3, .65, 1), trem(7, .7), reverb(3, .7, .4)),
  g("Wipeout Twang", "Surf", comp(-18, 4, 2), eq(0, 0, 3, 80), amp(0, .4, .7, 1), delay(1, 160, .25, .2), reverb(3, .75, .4)),
  // Reggae
  g("Offbeat Skank", "Reggae", comp(-20, 3, 2), amp(0, .2, .45, 2), delay(1, 380, .4, .28), reverb(3, .3, .12)),
  g("Dub Echo", "Reggae", amp(0, .2, .4, 2), delay(1, 560, .6, .45), reverb(3, .5, .22)),
  g("Island Warm", "Reggae", eq(3, 0, -2), amp(8, .2, .4, 1), chorus(.5, .25, .25), reverb(0, .3, .12)),
  // Lo-fi
  g("Dusty Cassette", "Lo-fi", lofi(10, 3, .5), amp(0, .25, .35, 1), delay(1, 340, .35, .25), reverb(0, .4, .18)),
  g("Bedroom Tape", "Lo-fi", lofi(12, 2, .4), vib(3, .2), chorus(.4, .3, .3), amp(8, .2, .4, 1), reverb(0, .35, .15)),
  g("Crunchy Radio", "Lo-fi", lofi(8, 5, .5), eq(-2, 3, -3, 200), amp(1, .3, .45, 1), reverb(0, .3, .1)),
  c("Direct Low", "Bass", eq(0, 0, 0, 30), comp(-20, 4, 3)),
  c("Studio Round", "Bass", comp(-20, 4, 3), amp(3, .3, .45, 4)),
  c("Rock Pillar", "Bass", comp(-18, 4, 2), od(.35, .45, .6), amp(3, .6, .5, 4), eq(1, 1, 1, 35)),
  c("Gritty Growl", "Bass", comp(-18, 4, 2), fuzz(0, .55, .45, .55), amp(3, .5, .5, 4)),
  c("Sub Synth Ride", "Bass", comp(-20, 5, 3), oct(.8, .6), fuzz(0, .3, .4, .5), amp(3, .35, .4, 4)),
  c("Slap Sparkle", "Bass", comp(-22, 6, 4), eq(3, -3, 5, 40), amp(3, .3, .6, 4)),
  c("Clear Voice", "Vocal", eq(0, 0, 2, 90), comp(-20, 3, 4), reverb(2, .45, .15)),
  c("Warm Studio", "Vocal", eq(2, -1, 1, 80), comp(-22, 4, 5), reverb(2, .5, .2)),
  c("Pop Sheen", "Vocal", eq(-1, 1, 5, 100), comp(-24, 4, 5), chorus(.6, .2, .15), delay(0, 240, .2, .12), reverb(2, .55, .22)),
  c("Rap Forward", "Vocal", gate(-55), eq(1, 3, 2, 110), comp(-26, 6, 6), delay(0, 180, .15, .1), reverb(0, .2, .06)),
  c("Radio Phone", "Vocal", eq(-10, 6, -6, 350), comp(-24, 6, 6), dist(.15, .5, .5)),
  c("Big Hall Voice", "Vocal", eq(0, 0, 1, 100), comp(-20, 3, 3), delay(0, 300, .25, .18), reverb(1, .85, .35)),
  c("Double Shimmer", "Vocal", eq(0, 0, 3, 100), comp(-22, 3, 4), chorus(.9, .55, .5), reverb(2, .5, .2)),
  c("Raw", "Vocal"),
  c("Acoustic From Electric", "Acoustic", comp(-20, 3, 2), acoustic(.6, .5), reverb(0, .35, .14)),
  c("Mic'd Polish", "Acoustic", eq(1, -1, 2, 80), comp(-22, 3, 3), acoustic(.5, .55), reverb(2, .45, .18)),
  c("Strum Bright", "Acoustic", comp(-20, 4, 3), acoustic(.4, .8), chorus(.5, .2, .15), reverb(1, .6, .22)),
  c("Fingerstyle Close", "Acoustic", comp(-24, 2.5, 2), acoustic(.65, .4), reverb(0, .25, .1)),
  // Keyboard FX (for synth tracks)
  c("Dry Keys", "Keyboard FX"),
  c("Lo-fi Tape Keys", "Keyboard FX", { lofi_on: true, lofi_bits: 11, lofi_rate: 2, lofi_wow: 0.55, lofi_tone: 5200, lofi_mix: 1 }, comp(-20, 3, 3), reverb(0, 0.5, 0.22)),
  c("Rotary Club", "Keyboard FX", od(0.2, 0.6, 0.6), { rotary_on: true, rotary_speed: 'fast', rotary_depth: 0.7 }, reverb(0, 0.4, 0.15)),
  c("Dream Chorus", "Keyboard FX", chorus(0.6, 0.7, 0.55), { ...delay(0, 350, 0.3, 0.2), delay_sync: '1/4' }, reverb(1, 0.7, 0.35)),
  c("Shimmer Wash", "Keyboard FX", chorus(0.3, 0.5, 0.4), { reverb_on: true, reverb_type: 'shimmer', reverb_size: 0.95, reverb_mix: 0.55 }),
  c("Ping-Pong Pluck", "Keyboard FX", eq(0, 0, 3), { ...delay(2, 350, 0.45, 0.4), delay_sync: '1/8.' }, reverb(2, 0.5, 0.2)),
  c("Bitcrush Arcade", "Keyboard FX", lofi(5, 8, 0.8), { ...delay(0, 150, 0.25, 0.2), delay_sync: '1/16' }),
  c("Phase Keys", "Keyboard FX", { ...phaser(0.35, 0.8, 0.55), phaser_mix: 0.5 }, reverb(2, 0.5, 0.2)),
  c("Filter Sweep", "Keyboard FX", { filter_on: true, filter_type: 'lowpass', filter_cutoff: 1800, filter_res: 6, filter_lfo: 0.8, filter_rate: 0.25 }, { ...delay(0, 450, 0.35, 0.25), delay_sync: '1/4.' }),
  c("Vibe Trem", "Keyboard FX", { ...trem(5.5, 0.6), trem_pan: true }, reverb(0, 0.45, 0.2)),
  c("Tape Wobble Pad", "Keyboard FX", vib(0.8, 0.5), chorus(0.4, 0.5, 0.4), delay(1, 420, 0.45, 0.3), reverb(1, 0.85, 0.4)),
  c("Synthwave Gloss", "Keyboard FX", comp(-20, 3, 3), chorus(0.5, 0.6, 0.45), { ...delay(2, 350, 0.4, 0.3), delay_sync: '1/8.' }, reverb(2, 0.7, 0.3)),
  c("Wah Clav", "Keyboard FX", wahAuto(0.7, 6), comp(-22, 4, 3), reverb(0, 0.3, 0.1)),
  c("Overdriven Organ", "Keyboard FX", amp(1, 0.45, 0.55, 2), { rotary_on: true, rotary_speed: 'slow', rotary_depth: 0.6 }, reverb(0, 0.35, 0.12)),
];

/** FX a new track starts with, like the Android app (imported audio and synths start dry). */
export const DEFAULT_FX: Record<string, string> = { guitar: 'Glass Clean', bass: 'Direct Low', voice: 'Clear Voice', synth: 'Dry Keys', audio: 'Dry' };
export const fxPreset = (name: string) => FX_PRESETS.find((p) => p.name === name);
