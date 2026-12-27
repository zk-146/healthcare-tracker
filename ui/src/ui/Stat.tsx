import type { ReactNode } from 'react';

interface StatProps {
  value: string;
  label: string;
  /** Small print under the label, e.g. the date of an older value. */
  note?: string;
  /** Anything further that belongs in the same tile. */
  children?: ReactNode;
}

export function Stat({ value, label, note, children }: StatProps) {
  return (
    <div className="stat">
      <b className="stat-value">{value}</b>
      <span className="stat-label">{label}</span>
      {note !== undefined && <span className="stat-note">{note}</span>}
      {children}
    </div>
  );
}
