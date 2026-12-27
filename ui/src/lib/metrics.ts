import type { DailyHealth } from '../api/types';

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
