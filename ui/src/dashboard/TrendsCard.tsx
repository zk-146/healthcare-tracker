import type { CSSProperties } from 'react';
import type { DailyHealth, SleepNight } from '../api/types';
import { formatDayLabel } from '../lib/days';
import {
  formatDuration,
  formatNumber,
  latestValue,
  seriesFor,
  sleepSeries,
  type MetricKey,
  type MetricPoint,
} from '../lib/metrics';
import { Card } from '../ui/Card';

interface TrendsCardProps {
  days: DailyHealth[];
  nights: SleepNight[];
  /** Ascending; every chart has one slot per day. */
  dayKeys: string[];
}

/**
 * Bars start at zero, so they suit amounts. Dots are placed between the window's lowest
 * and highest value, because bars from zero would hide small changes in a heart rate.
 */
type Mark = 'bar' | 'dot';

interface TrendMetric {
  key: MetricKey;
  title: string;
  decimals: number;
  mark: Mark;
}

const TREND_METRICS: TrendMetric[] = [
  { key: 'steps', title: 'Steps', decimals: 0, mark: 'bar' },
  { key: 'distanceKm', title: 'Distance (km)', decimals: 1, mark: 'bar' },
  { key: 'caloriesKcal', title: 'Calories burned (kcal)', decimals: 0, mark: 'bar' },
  { key: 'restingHeartRate', title: 'Resting heart rate (bpm)', decimals: 0, mark: 'dot' },
  { key: 'heartRateAvg', title: 'Average heart rate (bpm)', decimals: 0, mark: 'dot' },
  { key: 'hrvMs', title: 'Heart rate variability (ms)', decimals: 0, mark: 'dot' },
  { key: 'oxygenSaturationPct', title: 'Blood oxygen (%)', decimals: 1, mark: 'dot' },
  { key: 'respiratoryRate', title: 'Breathing rate (breaths/min)', decimals: 1, mark: 'dot' },
  { key: 'sleepTemperatureC', title: 'Skin temperature asleep (°C)', decimals: 1, mark: 'dot' },
  { key: 'vo2Max', title: 'Cardio fitness (VO₂ max)', decimals: 1, mark: 'dot' },
];

export function TrendsCard({ days, nights, dayKeys }: TrendsCardProps) {
  const heartRateRanges = heartRateRangeByDay(days);
  const metricCharts = TREND_METRICS.map(
    ({ key, title, decimals, mark }): TrendChartProps => ({
      title,
      points: seriesFor(days, dayKeys, key),
      format: (value) => formatNumber(value, decimals),
      mark,
      details: key === 'heartRateAvg' ? heartRateRanges : undefined,
    }),
  );
  const sleepChart: TrendChartProps = {
    title: 'Time asleep',
    points: sleepSeries(nights, dayKeys),
    format: formatDuration,
    mark: 'bar',
  };
  // The amounts come first, then sleep, then the levels.
  const firstDot = TREND_METRICS.findIndex((metric) => metric.mark === 'dot');
  const charts = [
    ...metricCharts.slice(0, firstDot),
    sleepChart,
    ...metricCharts.slice(firstDot),
  ].filter(({ points }) => latestValue(points) !== null);

  if (charts.length === 0) {
    return null; // TodayCard and the error notes explain why.
  }

  return (
    <Card title={`Last ${dayKeys.length} days`}>
      <p className="trends-note">Grey marks are days without data.</p>
      <div className="trends">
        {charts.map((chart) => (
          <TrendChart key={chart.title} {...chart} />
        ))}
      </div>
    </Card>
  );
}

interface TrendChartProps {
  title: string;
  points: MetricPoint[];
  format: (value: number) => string;
  mark: Mark;
  /** Extra hover text by day key. */
  details?: Map<string, string>;
}

function TrendChart({ title, points, format, mark, details }: TrendChartProps) {
  const latest = latestValue(points);
  if (latest === null || latest.value === null) {
    return null;
  }
  const values = points.flatMap((point) => (point.value === null ? [] : [point.value]));
  const low = Math.min(...values);
  const high = Math.max(...values);
  const latestDay = formatDayLabel(latest.dayKey);
  const range = `low ${format(low)}, high ${format(high)}`;
  const missing = points.length - values.length;
  const gaps = `${missing} ${missing === 1 ? 'day' : 'days'} without data`;

  return (
    <div>
      <h3 className="trend-title">{title}</h3>
      <div className="trend-figures">
        <span>
          <b className="trend-latest">{format(latest.value)}</b>
          <span>{latestDay}</span>
        </span>
        <span>{`Low ${format(low)} · High ${format(high)}`}</span>
      </div>

      <div
        className="trend-plot"
        role="img"
        aria-label={`${title}, last ${points.length} days: ${range}, latest ${format(latest.value)} on ${latestDay}, ${gaps}`}
      >
        {points.map(({ dayKey, value }) => (
          <div
            key={dayKey}
            className="trend-day"
            data-testid="trend-day"
            data-empty={value === null}
            title={`${formatDayLabel(dayKey)}: ${value === null ? 'no data' : format(value)}${details?.get(dayKey) ?? ''}`}
          >
            {value === null && <div className="trend-missing" />}
            {value !== null && mark === 'bar' && (
              <div className="trend-bar" style={{ height: `${high > 0 ? (value / high) * 100 : 0}%` }} />
            )}
            {value !== null && mark === 'dot' && (
              <div
                className="trend-dot"
                style={
                  {
                    // Values that print the same sit level, so dots never show a change
                    // the printed low and high deny.
                    '--position':
                      format(low) === format(high) ? 0.5 : (value - low) / (high - low),
                  } as CSSProperties
                }
              />
            )}
          </div>
        ))}
      </div>

      <div className="trend-axis" aria-hidden="true">
        <span>{formatDayLabel(points[0].dayKey)}</span>
        <span>{formatDayLabel(points[points.length - 1].dayKey)}</span>
      </div>
    </div>
  );
}

function heartRateRangeByDay(days: DailyHealth[]): Map<string, string> {
  const ranges = new Map<string, string>();
  for (const { date, heartRateMin, heartRateMax } of days) {
    if (heartRateMin !== null && heartRateMax !== null) {
      ranges.set(
        date,
        ` (lowest ${formatNumber(heartRateMin, 0)}, highest ${formatNumber(heartRateMax, 0)})`,
      );
    }
  }
  return ranges;
}
