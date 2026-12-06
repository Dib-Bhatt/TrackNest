import type { SynthPatch } from './params';

/** Linear ADSR level at `t` seconds after note-on (before release). */
export function envValueAt(t: number, a: number, d: number, s: number, peak: number, base = 0): number {
  if (t <= 0) return base;
  if (t < a) return base + (peak - base) * (t / a);
  if (t < a + d) return peak + (base + (peak - base) * s - peak) * ((t - a) / d);
  return base + (peak - base) * s;
}

/** Schedules an ADSR on `p`. With `relAt` (seconds after start) the release is baked in, so no cancel is needed. */
function scheduleEnv(p: AudioParam, t0: number, a: number, d: number, s: number, peak: number, base: number, relAt: number | null, r: number) {
  p.setValueAtTime(base, t0);
  const sus = base + (peak - base) * s;
  if (relAt === null || relAt >= a + d) {
    p.linearRampToValueAtTime(peak, t0 + a);
    p.linearRampToValueAtTime(sus, t0 + a + d);
  } else if (relAt >= a) {
    p.linearRampToValueAtTime(peak, t0 + a);
    p.linearRampToValueAtTime(envValueAt(relAt, a, d, s, peak, base), t0 + relAt);
  } else {
    p.linearRampToValueAtTime(envValueAt(relAt, a, d, s, peak, base), t0 + relAt);
  }
  if (relAt !== null) p.setTargetAtTime(base, t0 + relAt, r / 4);
}

const noiseCache = new WeakMap<BaseAudioContext, AudioBuffer>();
function noiseBuffer(ctx: BaseAudioContext): AudioBuffer {
  let b = noiseCache.get(ctx);
  if (!b) {
    b = ctx.createBuffer(1, ctx.sampleRate * 2, ctx.sampleRate);
    const d = b.getChannelData(0);
    for (let i = 0; i < d.length; i++) d[i] = Math.random() * 2 - 1;
    noiseCache.set(ctx, b);
  }
  return b;
}

export const midiToFreq = (m: number) => 440 * 2 ** ((m - 69) / 12);

export interface Voice { release(when: number): void; endsAt: number }

/** Polyphonic subtractive/FM synth. One instance per instrument track; it is stateless apart from glide. */
export class Synth {
  private lastFreq = 0;
  constructor(public patch: SynthPatch) {}

  /** Starts a note. Pass `dur` when the note length is known (playback, export); leave it out for live playing. */
  noteOn(ctx: BaseAudioContext, dest: AudioNode, midi: number, vel: number, when: number, dur?: number): Voice {
    const p = this.patch;
    const f = midiToFreq(midi);
    const relAt = dur === undefined ? null : Math.max(0.005, dur);
    const tail = Math.max(p.aR, 0.02) * 1.6 + 0.05;
    const endsAt = relAt === null ? Infinity : when + relAt + tail;

    const out = ctx.createGain();
    out.gain.value = 0;
    const filt = ctx.createBiquadFilter();
    filt.type = p.filterType;
    filt.Q.value = p.res;
    const trem = ctx.createGain();
    filt.connect(trem).connect(out).connect(dest);
    const sum = ctx.createGain();
    sum.connect(filt);

    const sources: AudioScheduledSourceNode[] = [];
    const carriers: OscillatorNode[] = [];
    const glideFrom = p.glide > 0 && this.lastFreq > 0 ? this.lastFreq : 0;
    this.lastFreq = f;
    const setFreq = (o: OscillatorNode, target: number) => {
      if (glideFrom) {
        o.frequency.setValueAtTime(glideFrom * (target / f), when);
        o.frequency.exponentialRampToValueAtTime(target, when + p.glide);
      } else o.frequency.setValueAtTime(target, when);
    };

    const layers = [
      { wave: p.wave1, freq: f * 2 ** p.oct1, fine: 0, level: 1 },
      { wave: p.wave2, freq: f * 2 ** p.oct2 * 2 ** (p.semi2 / 12), fine: p.fine2, level: p.mix2 },
    ];
    const u = Math.round(p.unison);
    for (const L of layers) {
      if (L.level <= 0) continue;
      for (let i = 0; i < u; i++) {
        const pos = u > 1 ? (i / (u - 1)) * 2 - 1 : 0;
        const o = ctx.createOscillator();
        o.type = L.wave;
        setFreq(o, L.freq);
        o.detune.value = L.fine + pos * p.detune;
        const g = ctx.createGain();
        g.gain.value = L.level / Math.sqrt(u);
        const pan = ctx.createStereoPanner();
        pan.pan.value = pos * p.spread;
        o.connect(g).connect(pan).connect(sum);
        sources.push(o); carriers.push(o);
      }
    }
    if (p.sub > 0) {
      const o = ctx.createOscillator();
      o.type = 'sine';
      setFreq(o, (f * 2 ** p.oct1) / 2);
      const g = ctx.createGain(); g.gain.value = p.sub;
      o.connect(g).connect(sum);
      sources.push(o);
    }
    if (p.noise > 0) {
      const n = ctx.createBufferSource();
      n.buffer = noiseBuffer(ctx); n.loop = true;
      const g = ctx.createGain(); g.gain.value = p.noise * 0.5;
      n.connect(g).connect(sum);
      sources.push(n);
    }
    if (p.fm > 0) {
      const m = ctx.createOscillator();
      m.type = 'sine';
      setFreq(m, f * p.fmRatio);
      const g = ctx.createGain();
      g.gain.value = p.fm * f; // modulation index * carrier frequency
      m.connect(g);
      for (const c of carriers) g.connect(c.frequency);
      sources.push(m);
    }
    if (p.lfoTarget !== 'off' && p.lfoDepth > 0) {
      const lfo = ctx.createOscillator();
      lfo.frequency.value = p.lfoRate;
      const g = ctx.createGain();
      lfo.connect(g);
      if (p.lfoTarget === 'pitch') { g.gain.value = p.lfoDepth * 100; for (const c of carriers) g.connect(c.detune); }
      else if (p.lfoTarget === 'filter') { g.gain.value = p.lfoDepth * p.cutoff * 0.7; g.connect(filt.frequency); }
      else { trem.gain.value = 1 - p.lfoDepth / 2; g.gain.value = p.lfoDepth / 2; g.connect(trem.gain); }
      sources.push(lfo);
    }

    const peak = p.gain * (1 - p.velSens + p.velSens * vel) * 0.5;
    const fPeak = Math.min(20000, Math.max(20, p.cutoff * 2 ** (p.envAmt * 6)));
    scheduleEnv(out.gain, when, p.aA, p.aD, p.aS, peak, 0, relAt, p.aR);
    scheduleEnv(filt.frequency, when, p.fA, p.fD, p.fS, fPeak, p.cutoff, relAt, p.fR);

    for (const s of sources) { s.start(when); if (relAt !== null) s.stop(endsAt); }

    const voice: Voice = {
      endsAt,
      release: (t: number) => {
        if (relAt !== null) return;
        const at = Math.max(t, when);
        const held = at - when;
        out.gain.cancelScheduledValues(at);
        out.gain.setValueAtTime(envValueAt(held, p.aA, p.aD, p.aS, peak), at);
        out.gain.setTargetAtTime(0, at, p.aR / 4);
        filt.frequency.cancelScheduledValues(at);
        filt.frequency.setValueAtTime(envValueAt(held, p.fA, p.fD, p.fS, fPeak, p.cutoff), at);
        filt.frequency.setTargetAtTime(p.cutoff, at, p.fR / 4);
        const stop = at + tail;
        voice.endsAt = stop;
        for (const s of sources) s.stop(stop);
      },
    };
    sources[0]?.addEventListener('ended', () => out.disconnect());
    return voice;
  }
}
