import type { DailyHealth, SleepNight } from '../api/types';

export type MetricKey = Exclude<keyof DailyHealth, 'date'>;

export interface MetricPoint {
  /** 'YYYY-MM-DD'. */
  dayKey: string;
  /** Null when nothing was recorded that day. */
  value: number | null;
}

/** One point per supplied day key, in the order given. Days without data stay as null gaps. */
export function seriesFor(
  rows: DailyHealth[],
  dayKeys: string[],
  key: MetricKey,
): MetricPoint[] {
  const byDay = new Map(rows.map((row) => [row.date, row[key]]));
  return dayKeys.map((dayKey) => ({ dayKey, value: byDay.get(dayKey) ?? null }));
}

/** False for a day on which nothing was recorded. */
export function hasAnyNumber({ date: _date, ...numbers }: DailyHealth): boolean {
  return Object.values(numbers).some((value) => value !== null);
}

/** One sleep per wake date: the main sleep, else the longest. */
export function mainSleepByDay(nights: SleepNight[]): Map<string, SleepNight> {
  const byDay = new Map<string, SleepNight>();
  for (const night of nights) {
    const chosen = byDay.get(night.wakeDate);
    if (chosen === undefined || outranks(night, chosen)) {
      byDay.set(night.wakeDate, night);
    }
  }
  return byDay;
}

function outranks(night: SleepNight, other: SleepNight): boolean {
  if (night.mainSleep !== other.mainSleep) {
    return night.mainSleep;
  }
  // An unknown length counts as shorter than any known one.
  return (night.minutesAsleep ?? -1) > (other.minutesAsleep ?? -1);
}

/** Minutes asleep in each day's main sleep, one point per day key like {@link seriesFor}. */
export function sleepSeries(nights: SleepNight[], dayKeys: string[]): MetricPoint[] {
  const byDay = mainSleepByDay(nights);
  return dayKeys.map((dayKey) => ({ dayKey, value: byDay.get(dayKey)?.minutesAsleep ?? null }));
}

/** The newest point that has a value, given points in ascending day order. */
export function latestValue(points: MetricPoint[]): MetricPoint | null {
  return points.filter((point) => point.value !== null).at(-1) ?? null;
}

export function formatNumber(value: number, decimals: number): string {
  return value.toLocaleString(undefined, {
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  });
}

/** e.g. "7h 17m", or "45m" under an hour. */
export function formatDuration(minutes: number): string {
  // Rounded before splitting, so 419.6 reads "7h 0m" and never "6h 60m".
  const total = Math.round(minutes);
  const hours = Math.floor(total / 60);
  return hours > 0 ? `${hours}h ${total % 60}m` : `${total}m`;
}
