import type { DailyHealth, GoogleHealthStatusResponse, SleepNight } from '../api/types';
import { formatDayLabel, toDayKey } from '../lib/days';
import {
  formatDuration,
  formatNumber,
  hasAnyNumber,
  latestValue,
  mainSleepByDay,
  seriesFor,
  type MetricKey,
} from '../lib/metrics';
import { Card } from '../ui/Card';
import { Stat } from '../ui/Stat';

interface TodayCardProps {
  /** Null while loading or when the request failed; likewise `nights`. */
  days: DailyHealth[] | null;
  nights: SleepNight[] | null;
  /** Ascending; the newest recorded value within these days is shown. */
  dayKeys: string[];
  today: Date;
  /** Null while loading or when the request failed. */
  syncStatus: GoogleHealthStatusResponse | null;
}

const TODAY_METRICS: { key: MetricKey; label: string }[] = [
  { key: 'steps', label: 'steps' },
  { key: 'restingHeartRate', label: 'resting heart rate (bpm)' },
  { key: 'hrvMs', label: 'heart rate variability (ms)' },
];

const SLEEP_STAGES = [
  { key: 'minutesLight', label: 'Light sleep' },
  { key: 'minutesDeep', label: 'Deep sleep' },
  { key: 'minutesRem', label: 'REM sleep' },
  { key: 'minutesAwake', label: 'Awake' },
] as const;

export function TodayCard({ days, nights, dayKeys, today, syncStatus }: TodayCardProps) {
  const todayKey = toDayKey(today);
  const dateNote = (dayKey: string) => (dayKey === todayKey ? undefined : formatDayLabel(dayKey));

  const stats = TODAY_METRICS.flatMap(({ key, label }) => {
    const latest = latestValue(seriesFor(days ?? [], dayKeys, key));
    if (latest === null || latest.value === null) {
      return [];
    }
    return [
      <Stat
        key={key}
        value={formatNumber(latest.value, 0)}
        label={label}
        note={dateNote(latest.dayKey)}
      />,
    ];
  });

  const sleepByDay = mainSleepByDay(nights ?? []);
  // The newest day whose main sleep has a known length.
  const latestSleep = dayKeys
    .flatMap((dayKey) => {
      const night = sleepByDay.get(dayKey);
      return night === undefined || night.minutesAsleep === null
        ? []
        : [{ dayKey, night, minutesAsleep: night.minutesAsleep }];
    })
    .at(-1);
  const hasTiles = stats.length > 0 || latestSleep !== undefined;

  // With a request still out or failed, we cannot say that there is no data.
  if (!hasTiles && (days === null || nights === null)) {
    return null;
  }

  return (
    <Card title="Today">
      {stats.length > 0 && <div className="stats-row today-stats">{stats}</div>}
      {latestSleep !== undefined && (
        <SleepTile
          minutesAsleep={latestSleep.minutesAsleep}
          night={latestSleep.night}
          note={dateNote(latestSleep.dayKey)}
        />
      )}
      {!hasTiles && (
        <p className="empty-note">
          {days?.some(hasAnyNumber) || (nights?.length ?? 0) > 0
            ? `No steps, resting heart rate or heart rate variability in the last ${dayKeys.length} days.`
            : describeNoData(syncStatus)}
        </p>
      )}
    </Card>
  );
}

interface SleepTileProps {
  minutesAsleep: number;
  night: SleepNight;
  note: string | undefined;
}

function SleepTile({ minutesAsleep, night, note }: SleepTileProps) {
  const stages = SLEEP_STAGES.flatMap(({ key, label }) => {
    const minutes = night[key];
    return minutes === null ? [] : [{ label, minutes }];
  });

  return (
    <div className="today-sleep">
      <Stat value={formatDuration(minutesAsleep)} label="time asleep" note={note}>
        {stages.length > 0 && (
          <ul className="sleep-stages">
            {stages.map(({ label, minutes }) => (
              <li key={label}>
                {label} <b>{formatDuration(minutes)}</b>
              </li>
            ))}
          </ul>
        )}
      </Stat>
    </div>
  );
}

/** Why there are no numbers, saying only what the sync status tells us. */
function describeNoData(syncStatus: GoogleHealthStatusResponse | null): string {
  if (syncStatus?.status === 'CONNECTED') {
    return 'Connected. Data appears after the next hourly sync.';
  }
  if (syncStatus?.connected === false) {
    return 'No daily data yet. Connect your watch to start.';
  }
  return 'No daily data yet.';
}
