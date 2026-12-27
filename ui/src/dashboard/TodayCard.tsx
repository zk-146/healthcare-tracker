import type { DailyHealth } from '../api/types';
import { formatDayLabel, toDayKey } from '../lib/days';
import { formatNumber, latestValue, seriesFor, type MetricKey } from '../lib/metrics';
import { Card } from '../ui/Card';
import { Stat } from '../ui/Stat';

interface TodayCardProps {
  days: DailyHealth[];
  /** Ascending; the newest recorded value within these days is shown. */
  dayKeys: string[];
  today: Date;
}

const TODAY_METRICS: { key: MetricKey; label: string }[] = [
  { key: 'steps', label: 'steps' },
  { key: 'restingHeartRate', label: 'resting heart rate (bpm)' },
  { key: 'hrvMs', label: 'heart rate variability (ms)' },
];

export function TodayCard({ days, dayKeys, today }: TodayCardProps) {
  const todayKey = toDayKey(today);
  const stats = TODAY_METRICS.flatMap(({ key, label }) => {
    const latest = latestValue(seriesFor(days, dayKeys, key));
    if (latest === null || latest.value === null) {
      return [];
    }
    const note = latest.dayKey === todayKey ? undefined : formatDayLabel(latest.dayKey);
    return [<Stat key={key} value={formatNumber(latest.value, 0)} label={label} note={note} />];
  });

  return (
    <Card title="Today">
      {stats.length > 0 ? (
        <div className="stats-row today-stats">{stats}</div>
      ) : (
        <p className="empty-note">
          {days.some(hasAnyNumber)
            ? `No steps, resting heart rate or heart rate variability in the last ${dayKeys.length} days.`
            : 'No daily data yet. Connect your watch to start.'}
        </p>
      )}
    </Card>
  );
}

function hasAnyNumber({ date: _date, ...numbers }: DailyHealth): boolean {
  return Object.values(numbers).some((value) => value !== null);
}
