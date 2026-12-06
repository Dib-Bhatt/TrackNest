import { audible, notesInWindow, projectEnd, type AudioClip, type Project, type Track } from '../model';
import { buildFx, ensureWorklets, fxTail, type Chain } from './fx';
import { Synth, type Voice } from './synth';
import { encodeWav } from './wav';

/**
 * Same pan law as the Android engine: mid/side, θ=(p+1)π/4, w=1-|p|/2.
 * L' = √2cosθ·M + w·S, R' = √2sinθ·M − w·S. Mono gets equal power with unity at centre; stereo FX
 * (ping-pong, chorus, reverb) keep half their width at hard pan instead of folding to one side.
 * Returns the 2x2 matrix [LL, RL, LR, RR] (output from input).
 */
export function panMatrix(p: number): [number, number, number, number] {
  p = Math.max(-1, Math.min(1, p));
  const th = ((p + 1) * Math.PI) / 4, w = 1 - 0.5 * Math.abs(p);
  const k0 = Math.SQRT2 * Math.cos(th), k2 = Math.SQRT2 * Math.sin(th);
  return [(k0 + w) / 2, (k0 - w) / 2, (k2 - w) / 2, (k2 + w) / 2];
}

class MsPan {
  readonly input: GainNode;
  readonly output: ChannelMergerNode;
  private g: GainNode[];
  constructor(ctx: BaseAudioContext, p: number) {
    this.input = ctx.createGain();
    this.input.channelCount = 2; this.input.channelCountMode = 'explicit'; this.input.channelInterpretation = 'speakers'; // mono -> L=R
    const split = ctx.createChannelSplitter(2);
    this.output = ctx.createChannelMerger(2);
    this.input.connect(split);
    this.g = [0, 1, 0, 1].map((ch, i) => {
      const g = ctx.createGain();
      split.connect(g, ch);
      g.connect(this.output, 0, i < 2 ? 0 : 1);
      return g;
    });
    this.set(p, 0, true);
  }
  set(p: number, when: number, now = false) {
    panMatrix(p).forEach((v, i) => (now ? (this.g[i].gain.value = v) : this.g[i].gain.setTargetAtTime(v, when, 0.015)));
  }
}

interface Strip { input: GainNode; chain: Chain; vol: GainNode; pan: MsPan; fxKey: string }

/** Track input -> FX -> volume -> pan -> dest. Used identically for playback and export. */
function buildStrip(ctx: BaseAudioContext, t: Track, bpm: number, dest: AudioNode, gain: number): Strip {
  const input = ctx.createGain();
  const chain = buildFx(ctx, t.fx, bpm);
  const vol = ctx.createGain(); vol.gain.value = gain;
  const pan = new MsPan(ctx, t.pan);
  input.connect(chain.input); chain.output.connect(vol).connect(pan.input); pan.output.connect(dest);
  return { input, chain, vol, pan, fxKey: JSON.stringify(t.fx) + bpm };
}

function buildMaster(ctx: BaseAudioContext): GainNode {
  const master = ctx.createGain();
  const lim = ctx.createDynamicsCompressor(); // safety limiter so stacked tracks don't clip the export
  lim.threshold.value = -1.5; lim.knee.value = 0; lim.ratio.value = 20; lim.attack.value = 0.002; lim.release.value = 0.1;
  master.connect(lim).connect(ctx.destination);
  return master;
}

/** Edge fades: 3 ms always (no clicks), or min(250 ms, length/4) when the clip's fade is switched on. */
export const fadeLen = (len: number, on?: boolean) => Math.min(on ? 0.25 : 0.003, len / 4);

function scheduleAudio(ctx: BaseAudioContext, c: AudioClip, buf: AudioBuffer, dest: AudioNode, origin: number, from: number) {
  const end = c.start + c.length;
  if (end <= from) return null;
  const skip = Math.max(0, from - c.start);
  const src = ctx.createBufferSource();
  src.buffer = buf;
  const g = ctx.createGain();
  const t0 = origin + c.start, t1 = origin + end, fi = fadeLen(c.length, c.fadeIn), fo = fadeLen(c.length, c.fadeOut);
  if (skip < fi) { g.gain.setValueAtTime(0, t0); g.gain.linearRampToValueAtTime(1, t0 + fi); }
  g.gain.setValueAtTime(1, Math.max(t0 + fi, t1 - fo)); g.gain.linearRampToValueAtTime(0, t1);
  src.connect(g).connect(dest);
  src.start(origin + c.start + skip, c.offset + skip, c.length - skip);
  return src;
}

export function peaks(buf: AudioBuffer, n: number): Float32Array {
  const out = new Float32Array(n);
  const d = buf.getChannelData(0);
  const step = Math.max(1, Math.floor(d.length / n));
  for (let i = 0; i < n; i++) {
    let m = 0;
    for (let j = i * step, e = Math.min(d.length, j + step); j < e; j++) { const v = Math.abs(d[j]); if (v > m) m = v; }
    out[i] = m;
  }
  return out;
}

/** Offline mixdown on the visitor's own machine: same graph as playback, rendered faster than real time. */
export async function renderMix(p: Project, buffers: Map<string, AudioBuffer>, bits: 16 | 24, sampleRate = 48000): Promise<Blob> {
  const tail = Math.max(0.5, ...p.tracks.map((t) => fxTail(t.fx, p.bpm)));
  const len = Math.ceil((projectEnd(p) + tail) * sampleRate);
  if (len <= tail * sampleRate) throw new Error('Nothing to export yet: record or import something first.');
  const ctx = new OfflineAudioContext(2, len, sampleRate);
  await ensureWorklets(ctx);
  const master = buildMaster(ctx);
  const anySolo = p.tracks.some((t) => t.solo);
  for (const t of p.tracks) {
    if (!audible(t, anySolo)) continue;
    const strip = buildStrip(ctx, t, p.bpm, master, t.volume);
    const synth = new Synth(t.synth);
    for (const c of t.clips) {
      if (c.kind === 'audio') { const b = buffers.get(c.blobId); if (b) scheduleAudio(ctx, c, b, strip.input, 0, 0); }
      else for (const nt of notesInWindow(c, 0, Infinity)) synth.noteOn(ctx, strip.input, nt.n, nt.v, nt.t, nt.d);
    }
  }
  const out = await ctx.startRendering();
  const chans = [out.getChannelData(0), out.getChannelData(1)];
  return new Blob([encodeWav(chans, sampleRate, bits)], { type: 'audio/wav' });
}

/** Live engine: one AudioContext, a strip per track, a look-ahead scheduler for notes and the metronome. */
export class Engine {
  ctx: AudioContext | null = null;
  private master!: GainNode;
  private strips = new Map<string, Strip>();
  private synths = new Map<string, Synth>();
  private project: Project | null = null;
  private origin = 0;
  private scheduledTo = 0;
  private timer = 0;
  private sources: AudioScheduledSourceNode[] = [];
  private voices: Voice[] = [];
  private live = new Map<string, Voice>();
  playing = false;
  metronome = false;
  buffers: Map<string, AudioBuffer> = new Map();

  async init(): Promise<AudioContext> {
    if (!this.ctx) {
      this.ctx = new AudioContext({ latencyHint: 'interactive' });
      await ensureWorklets(this.ctx);
      this.master = buildMaster(this.ctx);
      if (this.project) this.sync(this.project);
    }
    if (this.ctx.state !== 'running') await this.ctx.resume();
    return this.ctx;
  }

  /** Brings strips/synths in line with the project; FX chains are rebuilt only when their settings change. */
  sync(p: Project) {
    this.project = p;
    const ctx = this.ctx;
    if (!ctx) return;
    const anySolo = p.tracks.some((t) => t.solo);
    const ids = new Set(p.tracks.map((t) => t.id));
    for (const [id, s] of this.strips) if (!ids.has(id)) {
      if (this.monitored === id) this.monitor(null); s.chain.dispose(); s.pan.output.disconnect(); this.strips.delete(id); this.synths.delete(id); }
    for (const t of p.tracks) {
      const gain = audible(t, anySolo) ? t.volume : 0;
      let s = this.strips.get(t.id);
      const key = JSON.stringify(t.fx) + p.bpm;
      if (s && s.fxKey !== key) {
        s.input.disconnect(); s.chain.dispose();
        s.chain = buildFx(ctx, t.fx, p.bpm);
        s.input.connect(s.chain.input); s.chain.output.connect(s.vol);
        s.fxKey = key;
      }
      if (!s) { s = buildStrip(ctx, t, p.bpm, this.master, gain); this.strips.set(t.id, s); }
      s.vol.gain.setTargetAtTime(gain, ctx.currentTime, 0.015);
      s.pan.set(t.pan, ctx.currentTime);
      const syn = this.synths.get(t.id);
      if (syn) syn.patch = t.synth; else this.synths.set(t.id, new Synth(t.synth));
    }
  }

  get position(): number { return this.ctx && this.playing ? this.ctx.currentTime - this.origin : 0; }

  /** Starts playback at `from` seconds; `leadIn` seconds of metronome-only count-in come first. */
  async play(from: number, leadIn = 0) {
    const ctx = await this.init();
    const p = this.project!;
    this.stop();
    this.playing = true;
    this.origin = ctx.currentTime + 0.06 + leadIn - from;
    this.scheduledTo = from - leadIn;
    for (const t of p.tracks) {
      const s = this.strips.get(t.id)!;
      for (const c of t.clips) {
        if (c.kind !== 'audio') continue;
        const b = this.buffers.get(c.blobId);
        const src = b && scheduleAudio(ctx, c, b, s.input, this.origin, from);
        if (src) this.sources.push(src);
      }
    }
    const tick = () => {
      const horizon = ctx.currentTime - this.origin + 0.2;
      const lo = this.scheduledTo;
      for (const t of p.tracks) {
        const syn = this.synths.get(t.id), s = this.strips.get(t.id);
        if (!syn || !s) continue;
        for (const c of t.clips) {
          if (c.kind !== 'notes') continue;
          for (const nt of notesInWindow(c, Math.max(lo, from), horizon)) {
            this.voices.push(syn.noteOn(ctx, s.input, nt.n, nt.v, this.origin + nt.t, nt.d));
          }
        }
      }
      if (this.metronome) {
        const beat = 60 / p.bpm;
        for (let b = Math.ceil(lo / beat - 1e-9); b * beat < horizon; b++) this.click(this.origin + b * beat, b % (p.beatsPerBar || 4) === 0, p.clickVolume ?? 0.6);
      }
      this.scheduledTo = horizon;
      const now = ctx.currentTime;
      this.voices = this.voices.filter((v) => v.endsAt > now);
    };
    tick();
    this.timer = window.setInterval(tick, 25);
  }

  stop() {
    clearInterval(this.timer);
    const now = this.ctx?.currentTime ?? 0;
    for (const s of this.sources) { try { s.stop(); } catch { /* not started */ } }
    for (const v of this.voices) v.release(now);
    this.sources = []; this.voices = [];
    this.playing = false;
  }

  private click(when: number, accent: boolean, vol: number) {
    const ctx = this.ctx!;
    if (when < ctx.currentTime || vol <= 0) return;
    const o = ctx.createOscillator(); o.frequency.value = accent ? 1760 : 1180;
    const g = ctx.createGain();
    g.gain.setValueAtTime(0.0001, when);
    g.gain.exponentialRampToValueAtTime(Math.max(0.0002, (accent ? 0.8 : 0.5) * vol), when + 0.002);
    g.gain.exponentialRampToValueAtTime(0.0001, when + 0.05);
    o.connect(g).connect(ctx.destination); // metronome is never part of the mix
    o.start(when); o.stop(when + 0.06);
  }

  /** Live note from keyboard/MIDI; returns the time the note started (for recording). */
  noteOn(trackId: string, midi: number, vel: number): number {
    const ctx = this.ctx, syn = this.synths.get(trackId), s = this.strips.get(trackId);
    if (!ctx || !syn || !s) return 0;
    this.live.get(`${trackId}:${midi}`)?.release(ctx.currentTime);
    this.live.set(`${trackId}:${midi}`, syn.noteOn(ctx, s.input, midi, vel, ctx.currentTime));
    return ctx.currentTime;
  }

  noteOff(trackId: string, midi: number) {
    const k = `${trackId}:${midi}`;
    this.live.get(k)?.release(this.ctx!.currentTime);
    this.live.delete(k);
  }

  // ---- live input: mic -> input gain -> (noise reduction) -> recorder, meter, tuner, and optionally a track's FX ----
  private mic: { stream: MediaStream; src: MediaStreamAudioSourceNode; gain: GainNode; tap: GainNode; nr: AudioNode[]; dest: MediaStreamAudioDestinationNode; analyser: AnalyserNode } | null = null;
  private monitored: string | null = null;

  /** Opens the microphone (asks permission once). Returns the processed stream to record from. */
  async openMic(gainDb: number, noiseReduction: boolean): Promise<MediaStream> {
    const ctx = await this.init();
    if (!this.mic) {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false } });
      const src = ctx.createMediaStreamSource(stream);
      const gain = ctx.createGain(), tap = ctx.createGain();
      const dest = ctx.createMediaStreamDestination();
      const analyser = ctx.createAnalyser(); analyser.fftSize = 4096;
      tap.connect(dest); tap.connect(analyser);
      src.connect(gain);
      this.mic = { stream, src, gain, tap, nr: [], dest, analyser };
    }
    this.setInput(gainDb, noiseReduction);
    return this.mic.dest.stream;
  }

  /** Input gain (0..36 dB, applied before recording) and noise reduction (80 Hz low cut + gentle gate). */
  setInput(gainDb: number, noiseReduction: boolean) {
    const m = this.mic, ctx = this.ctx;
    if (!m || !ctx) return;
    m.gain.gain.value = 10 ** (gainDb / 20);
    if ((m.nr.length > 0) === noiseReduction) return;
    m.gain.disconnect(); m.nr.forEach((x) => x.disconnect()); m.nr = [];
    if (noiseReduction) {
      const hp = ctx.createBiquadFilter(); hp.type = 'highpass'; hp.frequency.value = 80;
      const gate = new AudioWorkletNode(ctx, 'tn-gate', { outputChannelCount: [2], parameterData: { thresh: -55 } });
      m.gain.connect(hp).connect(gate).connect(m.tap);
      m.nr = [hp, gate];
    } else m.gain.connect(m.tap);
  }

  /** Sends the live input through a track's FX so you hear the amp/effects while playing (null = off). */
  monitor(trackId: string | null) {
    const m = this.mic;
    if (this.monitored && m) { try { m.tap.disconnect(this.strips.get(this.monitored)!.input); } catch { /* strip gone */ } }
    this.monitored = null;
    const s = trackId ? this.strips.get(trackId) : undefined;
    if (m && s) { m.tap.connect(s.input); this.monitored = trackId; }
  }

  closeMic() {
    this.monitor(null);
    if (!this.mic) return;
    this.mic.stream.getTracks().forEach((t) => t.stop());
    this.mic.src.disconnect(); this.mic.tap.disconnect();
    this.mic = null;
  }

  get micOpen() { return !!this.mic; }

  /** Peak of the input over the analyser window (0..1), for the level meter. */
  inputPeak(): number {
    const a = this.mic?.analyser;
    if (!a) return 0;
    const d = new Float32Array(a.fftSize); a.getFloatTimeDomainData(d);
    let m = 0; for (const v of d) m = Math.max(m, Math.abs(v));
    return m;
  }

  /** Raw input samples for the tuner. */
  inputSamples(): { data: Float32Array; rate: number } | null {
    const a = this.mic?.analyser;
    if (!a || !this.ctx) return null;
    const d = new Float32Array(a.fftSize); a.getFloatTimeDomainData(d);
    return { data: d, rate: this.ctx.sampleRate };
  }

  /** Output + input latency the browser reports, in ms (for the latency fix). */
  reportedLatencyMs(): number {
    const c = this.ctx;
    return c ? Math.round(((c.baseLatency || 0) + (c.outputLatency || 0)) * 2000) : 0; // round trip ~ twice one-way
  }

  async decode(blob: Blob): Promise<AudioBuffer> {
    const ctx = await this.init();
    return ctx.decodeAudioData(await blob.arrayBuffer());
  }
}

export const engine = new Engine();
