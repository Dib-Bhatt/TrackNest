import { useEffect, useRef, useState, type CSSProperties } from 'react';
import { isNum, isOpt, type Field } from '../audio/params';

export function Slider(props: {
  label: string; value: number; min: number; max: number; step?: number; def: number;
  onChange: (v: number) => void; format?: (v: number) => string; color?: string; unit?: string; fromCenter?: boolean;
}) {
  const { label, value, min, max, step = 0.01, def, onChange, format, color = 'var(--accent)', unit, fromCenter } = props;
  const pct = ((value - min) / (max - min)) * 100;
  const c = fromCenter ? ((0 - min) / (max - min)) * 100 : 0;
  const fill = fromCenter
    ? `linear-gradient(90deg, var(--track) ${Math.min(c, pct)}%, ${color} ${Math.min(c, pct)}%, ${color} ${Math.max(c, pct)}%, var(--track) ${Math.max(c, pct)}%)`
    : `linear-gradient(90deg, ${color} ${pct}%, var(--track) ${pct}%)`;
  const text = format ? format(value) : `${+value.toFixed(step >= 1 ? 0 : step >= 0.1 ? 1 : 2)}${unit ? ' ' + unit : ''}`;
  return (
    <label className="slider" title="Double-click to reset">
      <span className="slider-label">{label}</span>
      <input
        type="range" min={min} max={max} step={step} value={value} aria-label={label} aria-valuetext={text}
        style={{ background: fill, '--knob': color } as CSSProperties}
        onChange={(e) => onChange(+e.target.value)} onDoubleClick={() => onChange(def)}
      />
      <span className="slider-value">{text}</span>
    </label>
  );
}

/** Renders a control for any schema field. */
export function FieldControl({ name, field, value, onChange, color }: { name: string; field: Field; value: unknown; onChange: (v: number | string | boolean) => void; color?: string }) {
  const label = field.label ?? name;
  if (isNum(field)) return <Slider label={label} value={value as number} min={field.min} max={field.max} step={field.step} def={field.def} unit={field.unit} onChange={onChange} color={color} />;
  if (isOpt(field))
    return (
      <label className="select">
        <span className="slider-label">{label}</span>
        <select value={value as string} onChange={(e) => onChange(e.target.value)}>
          {field.options.map((o) => <option key={o} value={o}>{o}</option>)}
        </select>
      </label>
    );
  return <Toggle label={label} on={value as boolean} onChange={onChange} />;
}

export function Toggle({ label, on, onChange }: { label: string; on: boolean; onChange: (v: boolean) => void }) {
  return (
    <button type="button" role="switch" aria-checked={on} className={`toggle ${on ? 'on' : ''}`} onClick={() => onChange(!on)}>
      <span className="toggle-dot" />{label}
    </button>
  );
}

export interface PresetLike { name: string; group: string }
/** Group chips + preset cards; "My presets" entries get rename/delete. */
export function PresetBrowser<T extends PresetLike>(props: {
  presets: T[]; mine: T[]; current: string; onPick: (p: T) => void;
  onRename: (from: string) => void; onDelete: (name: string) => void;
}) {
  const groups = ['All', ...new Set(props.presets.map((p) => p.group)), 'My presets'];
  const [group, setGroup] = useState('All');
  const list = group === 'My presets' ? props.mine : group === 'All' ? [...props.presets, ...props.mine] : props.presets.filter((p) => p.group === group);
  return (
    <div className="presets">
      <div className="chips">
        {groups.map((g) => <button key={g} className={`chip ${g === group ? 'on' : ''}`} onClick={() => setGroup(g)}>{g}</button>)}
      </div>
      <div className="preset-grid">
        {list.length === 0 && <p className="dim">Nothing here yet. Tweak a sound and press “Save preset”.</p>}
        {list.map((p) => (
          <div key={p.group + p.name} className={`preset ${p.name === props.current ? 'on' : ''}`}>
            <button className="preset-name" onClick={() => props.onPick(p)}>{p.name}<small>{p.group}</small></button>
            {p.group === 'My presets' && (
              <span className="preset-actions">
                <button aria-label={`Rename ${p.name}`} onClick={() => props.onRename(p.name)}>✎</button>
                <button aria-label={`Delete ${p.name}`} onClick={() => props.onDelete(p.name)}>✕</button>
              </span>
            )}
          </div>
        ))}
      </div>
    </div>
  );
}

const WHITE = [0, 2, 4, 5, 7, 9, 11];
const BLACK: Record<number, number> = { 1: 0, 3: 1, 6: 3, 8: 4, 10: 5 }; // semitone -> white key it sits after
export const KEYMAP = 'awsedftgyhujkolp;\''; // computer keys -> semitones from base C

/** Two-octave on-screen piano; press height sets velocity. */
export function Piano({ base, active, onDown, onUp }: { base: number; active: Set<number>; onDown: (n: number, v: number) => void; onUp: (n: number) => void }) {
  const held = useRef(new Map<number, number>());
  useEffect(() => () => { for (const n of held.current.values()) onUp(n); }, [onUp]);
  const keys: { n: number; black: boolean; x: number }[] = [];
  for (let o = 0; o < 2; o++) {
    WHITE.forEach((s, i) => keys.push({ n: base + o * 12 + s, black: false, x: o * 7 + i }));
    for (const [s, w] of Object.entries(BLACK)) keys.push({ n: base + o * 12 + +s, black: true, x: o * 7 + w + 0.68 });
  }
  keys.push({ n: base + 24, black: false, x: 14 });
  const down = (e: React.PointerEvent, n: number) => {
    (e.target as Element).setPointerCapture(e.pointerId);
    const r = (e.target as Element).getBoundingClientRect();
    held.current.set(e.pointerId, n);
    onDown(n, Math.min(1, Math.max(0.25, (e.clientY - r.top) / r.height)));
  };
  const up = (e: React.PointerEvent) => { const n = held.current.get(e.pointerId); if (n !== undefined) { held.current.delete(e.pointerId); onUp(n); } };
  return (
    <div className="piano" style={{ '--whites': 15 } as CSSProperties}>
      {keys.sort((a, b) => +a.black - +b.black).map((k) => (
        <div
          key={k.n} role="button" aria-label={`Note ${k.n}`}
          className={`key ${k.black ? 'black' : 'white'} ${active.has(k.n) ? 'down' : ''}`}
          style={{ left: `${(k.x / 15) * 100}%` }}
          onPointerDown={(e) => down(e, k.n)} onPointerUp={up} onPointerCancel={up}
        />
      ))}
    </div>
  );
}
