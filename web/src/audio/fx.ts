import type { FxParams } from './params';

export interface Chain { input: AudioNode; output: AudioNode; dispose(): void }

// Sample-and-hold + bit quantiser; Web Audio has no built-in downsampler.
const CRUSH_SRC = `
class TnCrush extends AudioWorkletProcessor {
  static get parameterDescriptors() { return [{ name: 'bits', defaultValue: 16 }, { name: 'rate', defaultValue: 1 }]; }
  constructor() { super(); this.n = 0; this.held = [0, 0]; }
  process(inputs, outputs, params) {
    const inp = inputs[0], out = outputs[0];
    const steps = Math.pow(2, params.bits[0] - 1), rate = Math.max(1, Math.round(params.rate[0]));
    for (let c = 0; c < out.length; c++) {
      const i = inp[c] || inp[0], o = out[c];
      if (!i) { o.fill(0); continue; }
      let n = this.n;
      for (let k = 0; k < o.length; k++) {
        if (n % rate === 0) this.held[c] = Math.round(i[k] * steps) / steps;
        o[k] = this.held[c]; n++;
      }
      if (c === out.length - 1) this.n = n % 1048576;
    }
    return true;
  }
}
registerProcessor('tn-crush', TnCrush);`;

const workletReady = new WeakMap<BaseAudioContext, Promise<void>>();
/** Must be awaited once per context before `buildFx` (the lo-fi module needs it). */
export function ensureWorklets(ctx: BaseAudioContext): Promise<void> {
  let p = workletReady.get(ctx);
  if (!p) {
    const url = URL.createObjectURL(new Blob([CRUSH_SRC], { type: 'application/javascript' }));
    p = ctx.audioWorklet.addModule(url);
    workletReady.set(ctx, p);
  }
  return p;
}

const irCache = new WeakMap<BaseAudioContext, Map<string, AudioBuffer>>();
function impulse(ctx: BaseAudioContext, type: string, size: number): AudioBuffer {
  const key = `${type}:${size.toFixed(2)}`;
  let m = irCache.get(ctx);
  if (!m) irCache.set(ctx, (m = new Map()));
  const hit = m.get(key);
  if (hit) return hit;
  const secs = size * ({ room: 1.2, plate: 2.6, hall: 4.5, shimmer: 7 } as Record<string, number>)[type];
  const sr = ctx.sampleRate;
  const len = Math.max(1, Math.floor(secs * sr));
  const b = ctx.createBuffer(2, len, sr);
  const damp = ({ room: 0.55, plate: 0.15, hall: 0.4, shimmer: 0.05 } as Record<string, number>)[type];
  const pre = Math.floor(sr * (type === 'room' ? 0.004 : 0.02));
  for (let c = 0; c < 2; c++) {
    const d = b.getChannelData(c);
    let lp = 0;
    for (let i = pre; i < len; i++) {
      const t = (i - pre) / (len - pre);
      const swell = type === 'shimmer' ? Math.min(1, t * 6) : 1;
      const k = damp * t; // darker as the tail goes on
      lp = lp * k + (Math.random() * 2 - 1) * (1 - k);
      d[i] = lp * swell * Math.pow(1 - t, type === 'room' ? 3 : 2);
    }
  }
  m.set(key, b);
  return b;
}

function curve(type: string, amount: number): Float32Array<ArrayBuffer> {
  const n = 2048, c = new Float32Array(n);
  const k = 1 + amount * 40;
  for (let i = 0; i < n; i++) {
    const x = (i / (n - 1)) * 2 - 1;
    if (type === 'hard') c[i] = Math.max(-0.8, Math.min(0.8, x * k)) / 0.8;
    else if (type === 'fuzz') { const y = Math.tanh(x * k * 2 + 0.2) - Math.tanh(0.2); c[i] = Math.sign(y) * Math.min(1, Math.abs(y) ** 0.6); }
    else c[i] = Math.tanh(x * k) / Math.tanh(k);
  }
  return c;
}

const DIV: Record<string, number> = { '1/16': 0.25, '1/8': 0.5, '1/8.': 0.75, '1/4': 1, '1/4.': 1.5, '1/2': 2 };
const dB = (x: number) => 10 ** (x / 20);

/** Builds the enabled modules in order. Shared by live playback and offline export, so both sound the same. */
export function buildFx(ctx: BaseAudioContext, p: FxParams, bpm: number): Chain {
  const n = (k: string) => p[k] as number;
  const input = ctx.createGain();
  let tail: AudioNode = input;
  const lfos: OscillatorNode[] = [];
  const lfo = (rate: number, depth: number, ...targets: AudioParam[]) => {
    const o = ctx.createOscillator(); o.frequency.value = rate;
    const g = ctx.createGain(); g.gain.value = depth;
    o.connect(g); for (const t of targets) g.connect(t);
    o.start(); lfos.push(o);
    return o;
  };
  const series = (...nodes: AudioNode[]) => { for (const x of nodes) { tail.connect(x); tail = x; } };
  /** input -> dry + wet(build) -> sum */
  const blend = (mix: number, build: (src: AudioNode, dst: AudioNode) => void) => {
    const sum = ctx.createGain();
    const dry = ctx.createGain(); dry.gain.value = 1 - mix;
    const wet = ctx.createGain(); wet.gain.value = mix;
    tail.connect(dry).connect(sum);
    build(tail, wet); wet.connect(sum);
    tail = sum;
  };

  if (p.eq_on) {
    const lo = ctx.createBiquadFilter(); lo.type = 'lowshelf'; lo.frequency.value = 250; lo.gain.value = n('eq_low');
    const mid = ctx.createBiquadFilter(); mid.type = 'peaking'; mid.frequency.value = 1200; mid.Q.value = 0.8; mid.gain.value = n('eq_mid');
    const hi = ctx.createBiquadFilter(); hi.type = 'highshelf'; hi.frequency.value = 4500; hi.gain.value = n('eq_high');
    series(lo, mid, hi);
  }
  if (p.comp_on) {
    const c = ctx.createDynamicsCompressor();
    c.threshold.value = n('comp_thresh'); c.ratio.value = n('comp_ratio'); c.attack.value = 0.005; c.release.value = 0.15; c.knee.value = 6;
    const g = ctx.createGain(); g.gain.value = dB(n('comp_makeup'));
    series(c, g);
  }
  if (p.drive_on) {
    const pre = ctx.createGain(); pre.gain.value = 1;
    const ws = ctx.createWaveShaper(); ws.curve = curve(p.drive_type as string, n('drive_amount')); ws.oversample = '4x';
    const tone = ctx.createBiquadFilter(); tone.type = 'lowpass'; tone.frequency.value = n('drive_tone'); tone.Q.value = 0.5;
    const lvl = ctx.createGain(); lvl.gain.value = n('drive_level');
    series(pre, ws, tone, lvl);
  }
  if (p.lofi_on) {
    blend(n('lofi_mix'), (src, dst) => {
      const crush = new AudioWorkletNode(ctx, 'tn-crush', { outputChannelCount: [2] });
      crush.parameters.get('bits')!.value = n('lofi_bits');
      crush.parameters.get('rate')!.value = n('lofi_rate');
      const wow = ctx.createDelay(0.05); wow.delayTime.value = 0.012;
      lfo(0.6, 0.004 * n('lofi_wow'), wow.delayTime);
      lfo(7.5, 0.0006 * n('lofi_wow'), wow.delayTime);
      const tone = ctx.createBiquadFilter(); tone.type = 'lowpass'; tone.frequency.value = n('lofi_tone');
      src.connect(crush).connect(wow).connect(tone).connect(dst);
    });
  }
  if (p.filter_on) {
    const f = ctx.createBiquadFilter(); f.type = p.filter_type as BiquadFilterType;
    f.frequency.value = n('filter_cutoff'); f.Q.value = n('filter_res');
    if (n('filter_lfo') > 0) lfo(n('filter_rate'), n('filter_cutoff') * 0.9 * n('filter_lfo'), f.frequency);
    series(f);
  }
  if (p.phaser_on) {
    blend(n('phaser_mix'), (src, dst) => {
      const head = ctx.createGain();
      src.connect(head);
      let x: AudioNode = head;
      const stages: BiquadFilterNode[] = [];
      for (let i = 0; i < 4; i++) {
        const ap = ctx.createBiquadFilter(); ap.type = 'allpass'; ap.frequency.value = 600 + i * 300; ap.Q.value = 0.7;
        x.connect(ap); x = ap; stages.push(ap);
      }
      lfo(n('phaser_rate'), 500 * n('phaser_depth'), ...stages.map((s) => s.frequency));
      const fbDelay = ctx.createDelay(0.01); fbDelay.delayTime.value = 0; // loops need a delay node
      const fb = ctx.createGain(); fb.gain.value = n('phaser_fb');
      x.connect(fbDelay).connect(fb).connect(head);
      x.connect(dst);
    });
  }
  if (p.flanger_on) {
    blend(n('flanger_mix'), (src, dst) => {
      const d = ctx.createDelay(0.05); d.delayTime.value = 0.004;
      lfo(n('flanger_rate'), 0.0035 * n('flanger_depth'), d.delayTime);
      const fb = ctx.createGain(); fb.gain.value = n('flanger_fb');
      src.connect(d); d.connect(fb).connect(d); d.connect(dst);
    });
  }
  if (p.chorus_on) {
    blend(n('chorus_mix'), (src, dst) => {
      [-1, 1].forEach((side, i) => {
        const d = ctx.createDelay(0.1); d.delayTime.value = 0.014 + i * 0.006;
        const o = lfo(n('chorus_rate') * (1 + i * 0.13), 0.005 * n('chorus_depth'), d.delayTime);
        o.detune.value = i * 300;
        const pan = ctx.createStereoPanner(); pan.pan.value = side * 0.8;
        src.connect(d).connect(pan).connect(dst);
      });
    });
  }
  if (p.trem_on) {
    if (p.trem_pan) {
      const pan = ctx.createStereoPanner();
      lfo(n('trem_rate'), n('trem_depth'), pan.pan);
      series(pan);
    } else {
      const g = ctx.createGain(); g.gain.value = 1 - n('trem_depth') / 2;
      lfo(n('trem_rate'), n('trem_depth') / 2, g.gain);
      series(g);
    }
  }
  if (p.rotary_on) {
    const rate = p.rotary_speed === 'fast' ? 6.6 : 0.8;
    const depth = n('rotary_depth');
    const d = ctx.createDelay(0.02); d.delayTime.value = 0.005;
    const g = ctx.createGain(); g.gain.value = 1 - depth * 0.25;
    const pan = ctx.createStereoPanner();
    lfo(rate, 0.0012 * depth, d.delayTime);
    lfo(rate, depth * 0.25, g.gain);
    lfo(rate * 0.97, depth * 0.7, pan.pan);
    series(d, g, pan);
  }
  if (p.delay_on) {
    blend(n('delay_mix'), (src, dst) => {
      const t = Math.min(1.9, (60 / bpm) * DIV[p.delay_div as string]);
      const tone = (x: AudioNode) => { const f = ctx.createBiquadFilter(); f.type = 'lowpass'; f.frequency.value = n('delay_tone'); x.connect(f); return f; };
      const fb = ctx.createGain(); fb.gain.value = n('delay_fb');
      if (p.delay_pingpong) {
        const mono = ctx.createGain(); mono.channelCount = 1; mono.channelCountMode = 'explicit';
        const dl = ctx.createDelay(2); dl.delayTime.value = t;
        const dr = ctx.createDelay(2); dr.delayTime.value = t;
        const merge = ctx.createChannelMerger(2);
        src.connect(mono).connect(dl);
        tone(dl).connect(dr);
        dr.connect(fb).connect(dl);
        dl.connect(merge, 0, 0); dr.connect(merge, 0, 1);
        merge.connect(dst);
      } else {
        const d = ctx.createDelay(2); d.delayTime.value = t;
        src.connect(d);
        tone(d).connect(fb).connect(d);
        d.connect(dst);
      }
    });
  }
  if (p.reverb_on) {
    blend(n('reverb_mix'), (src, dst) => {
      const cv = ctx.createConvolver();
      cv.buffer = impulse(ctx, p.reverb_type as string, n('reverb_size'));
      const hp = ctx.createBiquadFilter(); hp.type = 'highpass'; hp.frequency.value = p.reverb_type === 'shimmer' ? 600 : 150;
      src.connect(hp).connect(cv).connect(dst);
    });
  }
  return {
    input, output: tail,
    dispose() { for (const o of lfos) { try { o.stop(); } catch { /* already stopped */ } } input.disconnect(); tail.disconnect(); },
  };
}

/** Longest tail the chain can ring after the input stops, used to size exports. */
export function fxTail(p: FxParams, bpm: number): number {
  let t = 0.5;
  if (p.reverb_on) t = Math.max(t, (p.reverb_size as number) * 7);
  if (p.delay_on) t = Math.max(t, (60 / bpm) * 2 * 12 * (p.delay_fb as number));
  return Math.min(t, 12);
}
