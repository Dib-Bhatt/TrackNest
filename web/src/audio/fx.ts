import { AMP_MODELS, CAB_TYPES, type FxParams } from './params';

export interface Chain { input: AudioNode; output: AudioNode; dispose(): void }

// Stages Web Audio has no node for: bitcrusher, noise gate, envelope wah and analog-style octave-down.
// Same algorithms as the Android engine (Fx.cpp), ported to AudioWorklet.
const WORKLET_SRC = `
const onePole = (sec) => 1 - Math.exp(-1 / (sec * sampleRate));
class Biquad {
  constructor() { this.z1 = 0; this.z2 = 0; }
  lowpass(f0, q) {
    const w = 2 * Math.PI * Math.min(f0, 0.45 * sampleRate) / sampleRate, cw = Math.cos(w), al = Math.sin(w) / (2 * q), a0 = 1 + al;
    this.b0 = (1 - cw) / 2 / a0; this.b1 = (1 - cw) / a0; this.b2 = this.b0; this.a1 = -2 * cw / a0; this.a2 = (1 - al) / a0;
    return this;
  }
  run(x) { const y = this.b0 * x + this.z1; this.z1 = this.b1 * x - this.a1 * y + this.z2; this.z2 = this.b2 * x - this.a2 * y; return y; }
}
const mono = (inp, k) => inp.length > 1 ? 0.5 * (inp[0][k] + inp[1][k]) : inp[0][k];
const silent = (out) => { out.forEach((o) => o.fill(0)); return true; };

class TnCrush extends AudioWorkletProcessor {
  static get parameterDescriptors() { return [{ name: 'bits', defaultValue: 16 }, { name: 'rate', defaultValue: 1 }]; }
  constructor() { super(); this.cnt = [0, 0]; this.held = [0, 0]; }
  process(inputs, outputs, params) {
    const inp = inputs[0], out = outputs[0];
    if (!inp.length) return silent(out);
    const q = Math.pow(2, Math.round(params.bits[0]) - 1), r = Math.max(1, params.rate[0]);
    for (let c = 0; c < out.length; c++) {
      const i = inp[c] || inp[0], o = out[c];
      for (let k = 0; k < o.length; k++) {
        if ((this.cnt[c] += 1) >= r) { this.cnt[c] -= r; this.held[c] = Math.floor(i[k] * q + 0.5) / q; }
        o[k] = this.held[c];
      }
    }
    return true;
  }
}
registerProcessor('tn-crush', TnCrush);

class TnGate extends AudioWorkletProcessor {
  static get parameterDescriptors() { return [{ name: 'thresh', defaultValue: -60 }]; }
  constructor() {
    super(); this.env = 0; this.g = 1; this.holdN = Math.floor(0.03 * sampleRate); this.hold = this.holdN;
    this.att = onePole(0.001); this.rel = onePole(0.08); this.open = onePole(0.001); this.close = onePole(0.03);
  }
  process(inputs, outputs, params) {
    const inp = inputs[0], out = outputs[0];
    if (!inp.length) return silent(out);
    const thr = Math.pow(10, params.thresh[0] / 20);
    for (let k = 0; k < out[0].length; k++) {
      const x = Math.abs(mono(inp, k));
      this.env += (x > this.env ? this.att : this.rel) * (x - this.env);
      if (this.env > thr) this.hold = this.holdN; else if (this.hold > 0) this.hold--;
      const t = this.env > thr || this.hold > 0 ? 1 : 0;
      this.g += (t > this.g ? this.open : this.close) * (t - this.g);
      for (let c = 0; c < out.length; c++) out[c][k] = (inp[c] || inp[0])[k] * this.g;
    }
    return true;
  }
}
registerProcessor('tn-gate', TnGate);

class TnWah extends AudioWorkletProcessor {
  static get parameterDescriptors() {
    return [{ name: 'auto', defaultValue: 1 }, { name: 'sens', defaultValue: 0.5 }, { name: 'pos', defaultValue: 0.5 }, { name: 'q', defaultValue: 5 }];
  }
  constructor() { super(); this.env = 0; this.pos = 0.5; this.ic1 = 0; this.ic2 = 0; this.att = onePole(0.004); this.rel = onePole(0.06); }
  process(inputs, outputs, params) {
    const inp = inputs[0], out = outputs[0];
    if (!inp.length) return silent(out);
    const auto = params.auto[0] > 0.5, sens = 2 + params.sens[0] * 18, k = 1 / params.q[0];
    const n = out[0].length;
    for (let off = 0; off < n; off += 16) {
      const tgt = auto ? Math.min(1, this.env * sens) : params.pos[0];
      this.pos += 0.2 * (tgt - this.pos);
      const fc = Math.min(350 * Math.pow(6.5, this.pos), 0.45 * sampleRate);
      const g = Math.tan(Math.PI * fc / sampleRate), a1 = 1 / (1 + g * (g + k)), a2 = g * a1, a3 = g * a2;
      for (let i = off; i < Math.min(n, off + 16); i++) {
        const x = mono(inp, i), ax = Math.abs(x);
        this.env += (ax > this.env ? this.att : this.rel) * (ax - this.env);
        const v3 = x - this.ic2, v1 = a1 * this.ic1 + a2 * v3, v2 = this.ic2 + a2 * this.ic1 + a3 * v3;
        this.ic1 = 2 * v1 - this.ic1; this.ic2 = 2 * v2 - this.ic2;
        const y = v1 * k * 1.6; // k * bandpass = unity at the centre; +4 dB like a real wah
        for (let c = 0; c < out.length; c++) out[c][i] = y;
      }
    }
    return true;
  }
}
registerProcessor('tn-wah', TnWah);

class TnOct extends AudioWorkletProcessor {
  static get parameterDescriptors() { return [{ name: 'sub', defaultValue: 0.5 }, { name: 'dry', defaultValue: 1 }]; }
  constructor() {
    super();
    this.t1 = new Biquad().lowpass(330, 0.5412); this.t2 = new Biquad().lowpass(330, 1.3066);
    this.s1 = new Biquad().lowpass(180, 0.5412); this.s2 = new Biquad().lowpass(180, 1.3066);
    this.env = 0; this.pe = 0; this.state = 0; this.flip = false; this.envK = onePole(0.015); this.decay = Math.exp(-1 / (0.04 * sampleRate));
  }
  process(inputs, outputs, params) {
    const inp = inputs[0], out = outputs[0];
    if (!inp.length) return silent(out);
    const sub = params.sub[0], dry = params.dry[0];
    for (let k = 0; k < out[0].length; k++) {
      // isolate the fundamental, flip-flop on each rising zero crossing (square at f/2), scale by the envelope
      const x = mono(inp, k), y = this.t2.run(this.t1.run(x)), a = Math.abs(y);
      this.env += this.envK * (a - this.env);
      this.pe = Math.max(a, this.pe * this.decay);
      const th = Math.max(0.003, 0.3 * this.pe);
      if (this.state <= 0 && y > th) { this.state = 1; this.flip = !this.flip; } else if (this.state > 0 && y < -th) this.state = -1;
      const s = this.s2.run(this.s1.run((this.flip ? 1 : -1) * this.env * 1.5708));
      for (let c = 0; c < out.length; c++) out[c][k] = (inp[c] || inp[0])[k] * dry + s * sub;
    }
    return true;
  }
}
registerProcessor('tn-oct', TnOct);`;

const workletReady = new WeakMap<BaseAudioContext, Promise<void>>();
/** Must be awaited once per context before `buildFx`. */
export function ensureWorklets(ctx: BaseAudioContext): Promise<void> {
  let p = workletReady.get(ctx);
  if (!p) {
    const url = URL.createObjectURL(new Blob([WORKLET_SRC], { type: 'application/javascript' }));
    p = ctx.audioWorklet.addModule(url);
    workletReady.set(ctx, p);
  }
  return p;
}

const REVERB: Record<string, { secs: number; damp: number; pre: number; pow: number }> = {
  room: { secs: 1.4, damp: 0.5, pre: 0.004, pow: 3 },
  hall: { secs: 4.5, damp: 0.4, pre: 0.025, pow: 2 },
  plate: { secs: 2.8, damp: 0.12, pre: 0.008, pow: 2 },
  spring: { secs: 2.2, damp: 0.65, pre: 0.003, pow: 2.5 },
  shimmer: { secs: 7, damp: 0.05, pre: 0.02, pow: 2 },
};
const irCache = new WeakMap<BaseAudioContext, Map<string, AudioBuffer>>();
function impulse(ctx: BaseAudioContext, type: string, size: number): AudioBuffer {
  const key = `${type}:${size.toFixed(2)}`;
  let m = irCache.get(ctx);
  if (!m) irCache.set(ctx, (m = new Map()));
  const hit = m.get(key);
  if (hit) return hit;
  const r = REVERB[type] ?? REVERB.room, sr = ctx.sampleRate;
  const len = Math.max(2, Math.floor(r.secs * (0.25 + 0.75 * size) * sr));
  const b = ctx.createBuffer(2, len, sr);
  const pre = Math.min(len - 1, Math.floor(sr * r.pre)), boing = Math.floor(sr * 0.033);
  for (let c = 0; c < 2; c++) {
    const d = b.getChannelData(c);
    let lp = 0;
    for (let i = pre; i < len; i++) {
      const t = (i - pre) / (len - pre);
      const swell = type === 'shimmer' ? Math.min(1, t * 6) : 1;
      const k = Math.min(0.95, r.damp * (0.5 + t)); // darker as the tail goes on
      lp = lp * k + (Math.random() * 2 - 1) * (1 - k);
      const spring = type === 'spring' && (i - pre) % boing < 40 ? 3 : 1; // the chirpy repeats of a spring tank
      d[i] = lp * swell * spring * Math.pow(1 - t, r.pow);
    }
  }
  m.set(key, b);
  return b;
}

// Waveshaper curves with the pre-gain baked in (track input is assumed within ±1).
const N = 8192;
function shaper(f: (x: number) => number): Float32Array<ArrayBuffer> {
  const c = new Float32Array(N);
  for (let i = 0; i < N; i++) c[i] = f((i / (N - 1)) * 2 - 1);
  return c;
}
const softClip = (x: number) => (x <= -1.5 ? -1 : x >= 1.5 ? 1 : x - (4 / 27) * x * x * x);
const dB = (x: number) => 10 ** (x / 20);

// Amp voicings, index = model (same tables as the Android engine).
//                 clean crunch lead bass chime plexi hiGain metal jazz
const AMP_HP = [60, 120, 180, 30, 100, 120, 140, 180, 70];
const AMP_PF = [3000, 900, 1600, 700, 2500, 1400, 1800, 1200, 600];
const AMP_PG = [2, 4, 5, 2, 3, 4, 5, 4, 1];
const AMP_PQ = [1.0, 0.8, 0.9, 0.8, 0.9, 0.8, 0.9, 0.7, 0.8];
const AMP_GLO = [0, 10, 20, 0, 6, 12, 24, 30, 0];
const AMP_GHI = [12, 30, 46, 14, 34, 42, 54, 58, 8];
const AMP_LP = [5000, 5000, 5000, 3000, 5500, 4800, 4500, 4000, 3500];
const AMP_SHAPE = [0, 1, 2, 3, 1, 1, 2, 3, 0]; // 0 cubic, 1 tanh, 2 biased tanh, 3 tanh*0.8
// Speaker cabinets: high-pass, two resonances, 4th-order rolloff.  hp, f1, g1, q1, f2, g2, q2, lp
const CAB = [
  [100, 2200, 3, 1.2, 180, 2, 1.0, 5500],
  [80, 150, 2, 1.0, 2500, 3, 1.0, 5000],
  [70, 110, 3, 0.9, 2800, 3, 1.1, 4200],
  [35, 90, 3, 0.9, 800, -3, 0.8, 4500],
];
const DIV: Record<string, number> = { '1/16': 0.25, '1/8': 0.5, '1/8.': 0.75, '1/4': 1, '1/4.': 1.5, '1/2': 2 };
export const delaySeconds = (p: FxParams, bpm: number) =>
  Math.min(1.9, p.delay_sync === 'free' ? (p.delay_ms as number) / 1000 : (60 / bpm) * (DIV[p.delay_sync as string] ?? 1));

/** Builds the enabled stages in order. Shared by playback, live monitoring and offline export, so all sound the same. */
export function buildFx(ctx: BaseAudioContext, p: FxParams, bpm: number): Chain {
  const n = (k: string) => p[k] as number;
  const input = ctx.createGain();
  let tail: AudioNode = input;
  const lfos: OscillatorNode[] = [];
  const lfo = (rate: number, depth: number, targets: AudioParam[], type: OscillatorType = 'sine') => {
    const o = ctx.createOscillator(); o.frequency.value = rate; o.type = type;
    const g = ctx.createGain(); g.gain.value = depth;
    o.connect(g); for (const t of targets) g.connect(t);
    o.start(); lfos.push(o);
  };
  const biq = (type: BiquadFilterType, f: number, q = 0.7071, gain = 0) => {
    const b = ctx.createBiquadFilter(); b.type = type; b.frequency.value = f; b.Q.value = q; b.gain.value = gain; return b;
  };
  const gainNode = (v: number) => { const g = ctx.createGain(); g.gain.value = v; return g; };
  const ws = (f: (x: number) => number, os: OverSampleType = '4x') => { const w = ctx.createWaveShaper(); w.curve = shaper(f); w.oversample = os; return w; };
  const worklet = (name: string, params: Record<string, number>) =>
    new AudioWorkletNode(ctx, name, { outputChannelCount: [2], parameterData: params });
  const series = (...nodes: AudioNode[]) => { for (const x of nodes) { tail.connect(x); tail = x; } };
  /** tail -> dry + wet(build) -> sum */
  const blend = (mix: number, build: (src: AudioNode, dst: AudioNode) => void) => {
    const sum = ctx.createGain();
    tail.connect(gainNode(1 - mix)).connect(sum);
    const wet = gainNode(mix);
    build(tail, wet); wet.connect(sum);
    tail = sum;
  };

  if (p.gate_on) series(worklet('tn-gate', { thresh: n('gate_thresh') }));
  if (p.wah_on) series(worklet('tn-wah', { auto: p.wah_mode === 'auto' ? 1 : 0, sens: n('wah_sens'), pos: n('wah_pos'), q: n('wah_q') }));
  if (p.comp_on) {
    const c = ctx.createDynamicsCompressor();
    c.threshold.value = n('comp_thresh'); c.ratio.value = n('comp_ratio'); c.attack.value = 0.01; c.release.value = 0.12; c.knee.value = 6;
    series(c, gainNode(dB(n('comp_makeup'))));
  }
  if (p.boost_on) series(gainNode(dB(n('boost_db'))));
  if (p.od_on) { // tube-screamer voicing: bass cut + 720 Hz hump, symmetric soft clip, tone = post lowpass
    const g = dB(4 + 34 * n('od_drive'));
    series(biq('highpass', 100), biq('peaking', 720, 0.7, 7), ws((x) => Math.tanh(x * g), '2x'), biq('lowpass', 600 + n('od_tone') * 5400), gainNode(n('od_level') * 1.4));
  }
  if (p.dist_on) { // more gain, harder knee, steeper tone filter
    const g = dB(18 + 32 * n('dist_drive')), f = 800 + n('dist_tone') * 6200;
    series(biq('highpass', 120), biq('peaking', 1200, 0.5, 3), ws((x) => softClip(x * g), '2x'), biq('lowpass', f), biq('lowpass', f), gainNode(n('dist_level') * 0.9));
  }
  if (p.fuzz_on) { // silicon: asymmetric, square-ish; germanium: soft, biased; octave-up: rectified
    const type = p.fuzz_type as string, a = n('fuzz_amount'), f = 1000 + n('fuzz_tone') * 7000;
    const g = dB(type === 'silicon' ? 24 + 36 * a : type === 'germanium' ? 14 + 28 * a : 20 + 30 * a);
    const b0 = Math.tanh(0.4), b1 = Math.tanh(0.6);
    const fn = type === 'silicon' ? (x: number) => Math.tanh(4 * x * g + 0.4) - b0
      : type === 'germanium' ? (x: number) => Math.tanh(x * g + 0.6) - b1 : (x: number) => Math.tanh(2.5 * Math.abs(x * g));
    series(biq('highpass', 60), ws(fn, '2x'), biq('highpass', type === 'octave-up' ? 150 : 25), biq('lowpass', f), biq('lowpass', f), gainNode(n('fuzz_level') * 0.8));
  }
  if (p.oct_on) series(worklet('tn-oct', { sub: n('oct_sub'), dry: n('oct_dry') }));
  const cab = Math.max(0, CAB_TYPES.indexOf(p.cab_type as (typeof CAB_TYPES)[number]));
  if (p.amp_on) {
    const t = Math.max(0, AMP_MODELS.indexOf(p.amp_model as (typeof AMP_MODELS)[number]));
    const g = dB(AMP_GLO[t] + (AMP_GHI[t] - AMP_GLO[t]) * n('amp_drive'));
    const shape = AMP_SHAPE[t], bias = 0.3, bo = Math.tanh(bias);
    const f = shape === 0 ? (x: number) => softClip(x * g) : shape === 1 ? (x: number) => Math.tanh(x * g)
      : shape === 2 ? (x: number) => Math.tanh(x * g + bias) - bo : (x: number) => Math.tanh(x * g * 0.8);
    series(biq('highpass', AMP_HP[t]), biq('peaking', AMP_PF[t], AMP_PQ[t], AMP_PG[t]));
    const pre = tail;
    series(ws(f));
    if (t === 3) pre.connect(biq('lowpass', 150)).connect(gainNode(0.5)).connect(tail); // bass amp keeps its clean lows
    const tilt = (n('amp_tone') - 0.5) * 12; // -6..+6 dB around 800 Hz
    if (Math.abs(tilt) > 0.05) series(biq('lowshelf', 800, 0.7071, -tilt), biq('highshelf', 800, 0.7071, tilt));
    if (cab === 0) series(biq('highpass', t === 3 ? 40 : 80), biq('lowpass', AMP_LP[t]), biq('lowpass', AMP_LP[t])); // built-in speaker rolloff
    series(gainNode(n('amp_level')));
  }
  if (cab > 0) {
    const c = CAB[cab - 1];
    series(biq('highpass', c[0]), biq('peaking', c[1], c[3], c[2]), biq('peaking', c[4], c[6], c[5]), biq('lowpass', c[7], 0.5412), biq('lowpass', c[7], 1.3066));
  }
  if (p.acoustic_on) { // electric -> acoustic body: low resonances, boxy-mid scoop, air on top
    const body = n('acoustic_body');
    series(biq('highpass', 60), biq('peaking', 105, 1.2, 7 * body), biq('peaking', 230, 1.5, 3 * body), biq('peaking', 450, 1, -4 * body), biq('highshelf', 5000, 0.7071, 9 * n('acoustic_bright')));
  }
  if (p.eq_on) {
    if (n('eq_hpf') > 20.5) series(biq('highpass', n('eq_hpf')));
    series(biq('lowshelf', 120, 0.7071, n('eq_low')), biq('peaking', 1000, 0.9, n('eq_mid')), biq('highshelf', 6000, 0.7071, n('eq_high')));
  }
  if (p.filter_on) {
    const f = biq(p.filter_type as BiquadFilterType, n('filter_cutoff'), n('filter_res'));
    if (n('filter_lfo') > 0) lfo(n('filter_rate'), n('filter_cutoff') * 0.9 * n('filter_lfo'), [f.frequency]);
    series(f);
  }
  if (p.phaser_on) {
    blend(n('phaser_mix'), (src, dst) => {
      const head = ctx.createGain();
      src.connect(head);
      let x: AudioNode = head;
      const stages: BiquadFilterNode[] = [];
      for (let i = 0; i < 4; i++) { const ap = biq('allpass', 600 + i * 300, 0.7); x.connect(ap); x = ap; stages.push(ap); }
      lfo(n('phaser_rate'), 500 * n('phaser_depth'), stages.map((s) => s.frequency));
      const fbDelay = ctx.createDelay(0.01); fbDelay.delayTime.value = 0; // loops need a delay node
      x.connect(fbDelay).connect(gainNode(n('phaser_fb'))).connect(head);
      x.connect(dst);
    });
  }
  if (p.flanger_on) {
    blend(n('flanger_mix'), (src, dst) => {
      const d = ctx.createDelay(0.05); d.delayTime.value = 0.0005 + 0.003 * n('flanger_depth');
      lfo(n('flanger_rate'), 0.003 * n('flanger_depth'), [d.delayTime]);
      src.connect(d); d.connect(gainNode(n('flanger_fb'))).connect(d); d.connect(dst);
    });
  }
  if (p.trem_on) {
    const shape: OscillatorType = p.trem_shape === 'square' ? 'square' : 'sine';
    if (p.trem_pan) {
      const pan = ctx.createStereoPanner();
      lfo(n('trem_rate'), n('trem_depth'), [pan.pan], shape);
      series(pan);
    } else {
      const g = gainNode(1 - n('trem_depth') / 2);
      lfo(n('trem_rate'), n('trem_depth') / 2, [g.gain], shape);
      series(g);
    }
  }
  if (p.vib_on) { // 100% wet pitch wobble from a modulated 1..5 ms delay
    const d = ctx.createDelay(0.02); d.delayTime.value = 0.003;
    lfo(n('vib_rate'), 0.002 * n('vib_depth'), [d.delayTime]);
    series(d);
  }
  if (p.rotary_on) {
    const rate = p.rotary_speed === 'fast' ? 6.6 : 0.8, depth = n('rotary_depth');
    const d = ctx.createDelay(0.02); d.delayTime.value = 0.005;
    const g = gainNode(1 - depth * 0.25);
    const pan = ctx.createStereoPanner();
    lfo(rate, 0.0012 * depth, [d.delayTime]);
    lfo(rate, depth * 0.25, [g.gain]);
    lfo(rate * 0.97, depth * 0.7, [pan.pan]);
    series(d, g, pan);
  }
  if (p.chorus_on) {
    blend(n('chorus_mix'), (src, dst) => {
      const merge = ctx.createChannelMerger(2);
      [1, -1].forEach((sign, ch) => { // L and R swing in opposite directions for width
        const d = ctx.createDelay(0.1); d.delayTime.value = 0.013;
        lfo(n('chorus_rate'), sign * 0.007 * n('chorus_depth'), [d.delayTime]);
        const m = ctx.createGain(); m.channelCount = 1; m.channelCountMode = 'explicit';
        src.connect(m).connect(d).connect(merge, 0, ch);
      });
      merge.connect(dst);
    });
  }
  if (p.lofi_on) {
    blend(n('lofi_mix'), (src, dst) => {
      let x: AudioNode = src.connect(worklet('tn-crush', { bits: n('lofi_bits'), rate: n('lofi_rate') }));
      if (n('lofi_wow') > 0) {
        const wow = ctx.createDelay(0.05); wow.delayTime.value = 0.012;
        lfo(0.6, 0.004 * n('lofi_wow'), [wow.delayTime]);
        lfo(7.5, 0.0006 * n('lofi_wow'), [wow.delayTime]);
        x = x.connect(wow);
      }
      if (n('lofi_tone') < 15990) x = x.connect(biq('lowpass', n('lofi_tone')));
      x.connect(dst);
    });
  }
  if (p.delay_on) {
    blend(n('delay_mix'), (src, dst) => {
      const t = delaySeconds(p, bpm);
      const toned = (x: AudioNode) => (n('delay_tone') < 15990 ? x.connect(biq('lowpass', n('delay_tone'))) : x);
      const fb = gainNode(n('delay_fb'));
      if (p.delay_type === 'ping-pong') { // mono feed on the left, bounces L -> R -> L
        const monoIn = ctx.createGain(); monoIn.channelCount = 1; monoIn.channelCountMode = 'explicit';
        const dl = ctx.createDelay(2); dl.delayTime.value = t;
        const dr = ctx.createDelay(2); dr.delayTime.value = t;
        const merge = ctx.createChannelMerger(2);
        src.connect(monoIn).connect(dl);
        toned(dl).connect(dr);
        dr.connect(fb).connect(dl);
        dl.connect(merge, 0, 0); dr.connect(merge, 0, 1);
        merge.connect(dst);
      } else if (p.delay_type === 'tape') { // darker each repeat, soft-saturated feedback, wow + flutter
        const d = ctx.createDelay(2); d.delayTime.value = t;
        lfo(0.7, 0.0009, [d.delayTime]); lfo(5.5, 0.0003, [d.delayTime]);
        const lp = biq('lowpass', Math.min(3000, n('delay_tone')));
        src.connect(d).connect(lp);
        lp.connect(ws((x) => Math.tanh(x * 1.2) * 0.8333, 'none')).connect(fb).connect(d);
        lp.connect(dst);
      } else {
        const d = ctx.createDelay(2); d.delayTime.value = t;
        src.connect(d);
        toned(d).connect(fb).connect(d);
        d.connect(dst);
      }
    });
  }
  if (p.reverb_on) {
    blend(n('reverb_mix'), (src, dst) => {
      const cv = ctx.createConvolver();
      cv.buffer = impulse(ctx, p.reverb_type as string, n('reverb_size'));
      src.connect(biq('highpass', p.reverb_type === 'shimmer' ? 600 : 120)).connect(cv);
      (p.reverb_type === 'spring' ? cv.connect(biq('lowpass', 3500)) : cv).connect(dst);
    });
  }
  const bl = p.blend as number;
  if (bl < 0.999) { // whole-chain wet/dry against the untouched input
    const sum = ctx.createGain();
    input.connect(gainNode(1 - bl)).connect(sum);
    tail.connect(gainNode(bl)).connect(sum);
    tail = sum;
  }
  return {
    input, output: tail,
    dispose() { for (const o of lfos) { try { o.stop(); } catch { /* already stopped */ } } input.disconnect(); tail.disconnect(); },
  };
}

/** Longest tail the chain can ring after the input stops, used to size exports. */
export function fxTail(p: FxParams, bpm: number): number {
  let t = 0.5;
  if (p.reverb_on) t = Math.max(t, (REVERB[p.reverb_type as string]?.secs ?? 3) * (0.25 + 0.75 * (p.reverb_size as number)));
  if (p.delay_on) { // repeats until they fall 60 dB
    const fb = Math.max(0.01, p.delay_fb as number);
    t = Math.max(t, delaySeconds(p, bpm) * Math.min(60, Math.ceil(Math.log(0.001) / Math.log(fb))));
  }
  return Math.min(t, 12);
}
