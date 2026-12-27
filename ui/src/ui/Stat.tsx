interface StatProps {
  value: string;
  label: string;
  /** Small print under the label, e.g. the date of an older value. */
  note?: string;
}

export function Stat({ value, label, note }: StatProps) {
  return (
    <div className="stat">
      <b className="stat-value">{value}</b>
      <span className="stat-label">{label}</span>
      {note !== undefined && <span className="stat-note">{note}</span>}
    </div>
  );
}
