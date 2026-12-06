const NAMES = ['C', 'C#', 'D', 'D#', 'E', 'F', 'F#', 'G', 'G#', 'A', 'A#', 'B'];

/** Nearest equal-tempered note (A4 = 440 Hz) and how many cents `hz` is off it. Same as the Android tuner. */
export function noteFor(hz: number): { name: string; octave: number; cents: number } {
  const midi = 69 + 12 * Math.log2(hz / 440);
  const n = Math.round(midi);
  return { name: NAMES[((n % 12) + 12) % 12], octave: Math.floor(n / 12) - 1, cents: (midi - n) * 100 };
}

/** YIN pitch estimate in Hz for 40..1500 Hz, or 0 when the signal is too quiet or unpitched. */
export function detectPitch(x: Float32Array, rate: number): number {
  let rms = 0;
  for (const v of x) rms += v * v;
  if (Math.sqrt(rms / x.length) < 0.01) return 0;
  const maxLag = Math.min(Math.floor(rate / 40), Math.floor(x.length / 2)), minLag = Math.floor(rate / 1500);
  const w = x.length - maxLag;
  const d = new Float32Array(maxLag + 1);
  for (let lag = 1; lag <= maxLag; lag++) {
    let s = 0;
    for (let i = 0; i < w; i++) { const t = x[i] - x[i + lag]; s += t * t; }
    d[lag] = s;
  }
  // cumulative mean normalised difference; the first dip under the threshold wins
  let sum = 0;
  for (let lag = 1; lag <= maxLag; lag++) {
    sum += d[lag];
    d[lag] = sum ? (d[lag] * lag) / sum : 1;
  }
  for (let lag = Math.max(2, minLag); lag < maxLag; lag++) {
    if (d[lag] < 0.12) {
      while (lag + 1 < maxLag && d[lag + 1] < d[lag]) lag++;
      const a = d[lag - 1], b = d[lag], c = d[lag + 1];
      const den = a - 2 * b + c;
      return rate / (lag + (den ? (a - c) / (2 * den) : 0)); // parabolic interpolation
    }
  }
  return 0;
}
