import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { COLORS, KIND_LABEL, projectEnd, type Clip, type Project, type Track } from '../model';
import type { TrackEdit } from './Panels';

export const HEAD_W = 196;
const LANE_H = 84;
const INSET = 12; // empty strip above/below clips: touching it always scrolls, never grabs a clip

function Wave({ peaks, clip, total, color }: { peaks?: Float32Array; clip: Clip & { kind: 'audio' }; total: number; color: string }) {
  const ref = useRef<HTMLCanvasElement>(null);
  useLayoutEffect(() => {
    const c = ref.current;
    if (!c || !peaks) return;
    const w = (c.width = c.clientWidth * devicePixelRatio), h = (c.height = c.clientHeight * devicePixelRatio);
    const g = c.getContext('2d')!;
    g.fillStyle = color;
    const a = (clip.offset / total) * peaks.length, b = ((clip.offset + clip.length) / total) * peaks.length;
    for (let x = 0; x < w; x++) {
      const v = peaks[Math.min(peaks.length - 1, Math.floor(a + ((b - a) * x) / w))] ?? 0;
      const hh = Math.max(1, v * h * 0.92);
      g.fillRect(x, (h - hh) / 2, 1, hh);
    }
  }, [peaks, clip.offset, clip.length, total, color]);
  return <canvas ref={ref} className="clip-canvas" />;
}

function Notes({ clip, color }: { clip: Clip & { kind: 'notes' }; color: string }) {
  if (!clip.notes.length) return null;
  const lo = Math.min(...clip.notes.map((n) => n.n)) - 1, hi = Math.max(...clip.notes.map((n) => n.n)) + 1;
  return (
    <svg className="clip-canvas" viewBox={`0 0 ${clip.length} ${hi - lo}`} preserveAspectRatio="none">
      {clip.notes.map((n, i) => <rect key={i} x={n.t} y={hi - n.n - 1} width={Math.max(0.03, n.d)} height={0.8} fill={color} />)}
    </svg>
  );
}

export function Timeline(props: {
  project: Project; px: number; cursor: number; getPos: () => number | null;
  selectedClip: string | null; selectedTrack: string | null;
  peaks: Map<string, Float32Array>; durations: Map<string, number>;
  onSelectClip: (id: string | null, trackId?: string) => void; onSelectTrack: (id: string) => void;
  onMoveClip: (trackId: string, clipId: string, start: number) => void; onSeek: (t: number) => void;
  onEdit: TrackEdit; onDeleteTrack: (t: Track) => void;
  onTrimClip: (trackId: string, clip: Clip) => void; onDuplicateTrack: (t: Track) => void; onClearTrack: (t: Track) => void;
}) {
  const { project: p, px } = props;
  const scroller = useRef<HTMLDivElement>(null);
  const head = useRef<HTMLDivElement>(null);
  const [drag, setDrag] = useState<{ id: string; start: number } | null>(null);
  const [trim, setTrim] = useState<Clip | null>(null);
  const trimRef = useRef<{ c: Clip; side: 'l' | 'r'; x0: number } | null>(null);
  const dragRef = useRef<{ id: string; x0: number; s0: number; moved: boolean } | null>(null);
  const beat = 60 / p.bpm;
  const len = Math.max(projectEnd(p) + 30, 60);
  const width = len * px;

  // playhead follows the engine without re-rendering React
  useEffect(() => {
    let raf = 0;
    const loop = () => {
      const pos = props.getPos();
      const t = pos ?? props.cursor;
      if (head.current) head.current.style.transform = `translateX(${HEAD_W + t * px}px)`;
      const s = scroller.current;
      if (pos !== null && s) {
        const x = HEAD_W + pos * px;
        if (x > s.scrollLeft + s.clientWidth - 40) s.scrollLeft = x - HEAD_W - 40;
      }
      raf = requestAnimationFrame(loop);
    };
    loop();
    return () => cancelAnimationFrame(raf);
  }, [props.getPos, props.cursor, px]);

  const timeAt = (clientX: number) => {
    const s = scroller.current!;
    return Math.max(0, (clientX - s.getBoundingClientRect().left + s.scrollLeft - HEAD_W) / px);
  };

  const ticks = [];
  const every = px * beat < 18 ? 4 : 1; // only bar lines when zoomed out
  for (let b = 0; b * beat < len; b += every) {
    ticks.push(
      <div key={b} className={`tick ${b % 4 === 0 ? 'bar' : ''}`} style={{ left: b * beat * px }}>
        {b % 4 === 0 && <span>{b / 4 + 1}</span>}
      </div>,
    );
  }

  return (
    <div className="timeline" ref={scroller}>
      <div className="tl-inner" style={{ width: width + HEAD_W }}>
        <div className="ruler-row">
          <div className="corner">Bars</div>
          <div className="ruler" style={{ width }} onPointerDown={(e) => props.onSeek(timeAt(e.clientX))}>{ticks}</div>
        </div>
        {p.tracks.map((t) => {
          const color = COLORS[t.color];
          const sel = t.id === props.selectedTrack;
          return (
            <div key={t.id} className={`row ${sel ? 'sel' : ''}`} style={{ height: LANE_H }}>
              <div className="lane-head" style={{ borderLeftColor: color }} onClick={() => props.onSelectTrack(t.id)}>
                <input className="track-name" value={t.name} aria-label="Track name"
                  onChange={(e) => props.onEdit(t.id, { name: e.target.value.slice(0, 32) }, `name:${t.id}`)} />
                <div className="head-btns">
                  <span className="badge">{KIND_LABEL[t.kind]}</span>
                  <button className={`mini ${t.mute ? 'on' : ''}`} aria-pressed={t.mute} title="Mute" onClick={(e) => { e.stopPropagation(); props.onEdit(t.id, { mute: !t.mute }); }}>M</button>
                  <button className={`mini ${t.solo ? 'on solo' : ''}`} aria-pressed={t.solo} title="Solo" onClick={(e) => { e.stopPropagation(); props.onEdit(t.id, { solo: !t.solo }); }}>S</button>
                  <details className="track-menu" onClick={(e) => e.stopPropagation()}>
                    <summary className="mini" aria-label={`More for ${t.name}`}>⋯</summary>
                    <div className="menu">
                      <button onClick={(e) => { (e.currentTarget.closest('details') as HTMLDetailsElement).open = false; const n = window.prompt('Track name', t.name)?.trim(); if (n) props.onEdit(t.id, { name: n.slice(0, 32) }); }}>Rename</button>
                      <button onClick={(e) => { (e.currentTarget.closest('details') as HTMLDetailsElement).open = false; props.onDuplicateTrack(t); }}>Duplicate (settings only)</button>
                      <button onClick={(e) => { (e.currentTarget.closest('details') as HTMLDetailsElement).open = false; props.onClearTrack(t); }}>Clear audio</button>
                      <button onClick={(e) => { (e.currentTarget.closest('details') as HTMLDetailsElement).open = false; props.onDeleteTrack(t); }}>Delete track</button>
                    </div>
                  </details>
                </div>
              </div>
              <div className="lane" style={{ width }} onPointerDown={(e) => {
                if (e.target === e.currentTarget) { props.onSelectClip(null); props.onSelectTrack(t.id); props.onSeek(timeAt(e.clientX)); }
              }}>
                {t.clips.map((c0) => {
                  const c = trim?.id === c0.id ? trim : c0;
                  const isSel = c.id === props.selectedClip;
                  const start = drag?.id === c.id ? drag.start : c.start;
                  const edge = (side: 'l' | 'r') => (
                    <div className={`trim ${side}`} title="Drag to trim" aria-label={side === 'l' ? 'Trim start' : 'Trim end'}
                      onPointerDown={(e) => { e.stopPropagation(); (e.currentTarget as Element).setPointerCapture(e.pointerId); trimRef.current = { c: c0, side, x0: e.clientX }; }}
                      onPointerMove={(e) => {
                        const r = trimRef.current;
                        if (!r) return;
                        const min = 0.01, src = r.c;
                        let d = (e.clientX - r.x0) / px;
                        if (!e.altKey) { const g = beat / 4; d = Math.round((src.start + (r.side === 'r' ? src.length : 0) + d) / g) * g - (src.start + (r.side === 'r' ? src.length : 0)); }
                        if (r.side === 'r') {
                          const room = src.kind === 'audio' ? (props.durations.get(src.blobId) ?? src.offset + src.length) - src.offset : Infinity;
                          setTrim({ ...src, length: Math.min(room, Math.max(min, src.length + d)) });
                        } else {
                          const lo = src.kind === 'audio' ? -src.offset : -src.start;
                          d = Math.min(src.length - min, Math.max(Math.max(lo, -src.start), d));
                          setTrim(src.kind === 'audio'
                            ? { ...src, start: src.start + d, offset: src.offset + d, length: src.length - d }
                            : { ...src, start: src.start + d, length: src.length - d, notes: src.notes.map((nt) => ({ ...nt, t: nt.t - d })).filter((nt) => nt.t >= 0) });
                        }
                      }}
                      onPointerUp={() => { const r = trimRef.current; trimRef.current = null; if (r && trim) props.onTrimClip(t.id, trim); setTrim(null); }} />
                  );
                  return (
                    <div key={c.id} className={`clip ${isSel ? 'sel' : ''}`}
                      style={{ left: start * px, width: Math.max(4, c.length * px), top: INSET, bottom: INSET, '--c': color } as React.CSSProperties}
                      onPointerDown={(e) => {
                        e.stopPropagation();
                        if (!isSel) { props.onSelectClip(c.id, t.id); return; } // first touch only selects
                        (e.currentTarget as Element).setPointerCapture(e.pointerId);
                        dragRef.current = { id: c.id, x0: e.clientX, s0: c.start, moved: false };
                      }}
                      onPointerMove={(e) => {
                        const d = dragRef.current;
                        if (!d) return;
                        const dx = e.clientX - d.x0;
                        if (!d.moved && Math.abs(dx) < 4) return;
                        d.moved = true;
                        let s = Math.max(0, d.s0 + dx / px);
                        if (!e.altKey) s = Math.round(s / (beat / 4)) * (beat / 4); // snap to 1/16; hold Alt for free
                        setDrag({ id: c.id, start: s });
                      }}
                      onPointerUp={() => {
                        const d = dragRef.current;
                        dragRef.current = null;
                        if (d?.moved && drag) props.onMoveClip(t.id, c.id, drag.start);
                        setDrag(null);
                      }}>
                      {isSel && edge('l')}{isSel && edge('r')}
                      {c.kind === 'audio' && (c.fadeIn || c.fadeOut) && <span className="fade-tag">{c.fadeIn ? '◢' : ''}{c.fadeOut ? '◣' : ''}</span>}
                      {c.kind === 'audio'
                        ? <Wave peaks={props.peaks.get(c.blobId)} clip={c} total={props.durations.get(c.blobId) ?? c.length} color={color} />
                        : <Notes clip={c} color={color} />}
                    </div>
                  );
                })}
              </div>
            </div>
          );
        })}
        <div className="row spacer" style={{ height: LANE_H }} />
        <div className="playhead" ref={head} />
      </div>
    </div>
  );
}
