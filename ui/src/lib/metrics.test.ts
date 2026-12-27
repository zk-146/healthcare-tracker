import { describe, expect, it } from 'vitest';
import { dailyHealth } from '../testing/dailyHealth';
import { rollingWindow } from './days';
import { formatNumber, latestValue, seriesFor } from './metrics';

const dayKeys = rollingWindow(new Date(2026, 7, 27), 30);

describe('seriesFor', () => {
  it('returns one point per day key, in order, with null for absent days', () => {
    const points = seriesFor([dailyHealth('2026-08-26', { steps: 5000 })], dayKeys, 'steps');

    expect(points.map((point) => point.dayKey)).toEqual(dayKeys);
    expect(points).toHaveLength(30);
    expect(points[28]).toEqual({ dayKey: '2026-08-26', value: 5000 });
    expect(points.filter((point) => point.value === null)).toHaveLength(29);
  });

  it('keeps a real zero as zero and a null as null', () => {
    const rows = [dailyHealth('2026-08-25'), dailyHealth('2026-08-26', { steps: 0 })];
    const points = seriesFor(rows, dayKeys, 'steps');

    expect(points[27].value).toBeNull();
    expect(points[28].value).toBe(0);
  });

  it('ignores rows outside the window', () => {
    const points = seriesFor([dailyHealth('2026-01-01', { steps: 9 })], dayKeys, 'steps');

    expect(points.every((point) => point.value === null)).toBe(true);
  });
});

describe('latestValue', () => {
  it('finds the newest point that has a value, counting zero as a value', () => {
    const rows = [dailyHealth('2026-08-20', { steps: 100 }), dailyHealth('2026-08-25', { steps: 0 })];

    expect(latestValue(seriesFor(rows, dayKeys, 'steps'))).toEqual({
      dayKey: '2026-08-25',
      value: 0,
    });
  });

  it('is null when nothing was recorded', () => {
    expect(latestValue(seriesFor([], dayKeys, 'steps'))).toBeNull();
  });
});

describe('formatNumber', () => {
  it('groups thousands and prints a fixed number of decimals', () => {
    expect(formatNumber(12345.6, 0)).toBe('12,346');
    expect(formatNumber(97, 1)).toBe('97.0');
  });
});
