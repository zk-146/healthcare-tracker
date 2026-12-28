import { describe, expect, it } from 'vitest';
import { dailyHealth } from '../testing/dailyHealth';
import { rollingWindow } from './days';
import { sleepNight } from '../testing/sleepNight';
import {
  formatDuration,
  formatNumber,
  latestValue,
  mainSleepByDay,
  seriesFor,
  sleepSeries,
} from './metrics';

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

describe('mainSleepByDay', () => {
  const day = '2026-08-27';
  const chosen = (...nights: ReturnType<typeof sleepNight>[]) =>
    mainSleepByDay(nights).get(day)?.minutesAsleep;

  it('picks the main sleep over a longer nap', () => {
    const night = sleepNight(day, { minutesAsleep: 300 });
    const nap = sleepNight(day, { minutesAsleep: 400, mainSleep: false });

    expect(chosen(night, nap)).toBe(300);
    expect(chosen(nap, night)).toBe(300);
  });

  it('picks the longest of two main sleeps', () => {
    const short = sleepNight(day, { minutesAsleep: 120 });
    const long = sleepNight(day, { minutesAsleep: 420 });

    expect(chosen(short, long)).toBe(420);
    expect(chosen(long, short)).toBe(420);
  });

  it('picks the longest when none is flagged main, with unknown lengths last', () => {
    const unknown = sleepNight(day, { mainSleep: false });
    const nap = sleepNight(day, { minutesAsleep: 0, mainSleep: false });
    const longer = sleepNight(day, { minutesAsleep: 90, mainSleep: false });

    expect(chosen(unknown, nap)).toBe(0);
    expect(chosen(nap, unknown)).toBe(0);
    expect(chosen(unknown, longer, nap)).toBe(90);
  });

  it('keys each sleep by its wake date', () => {
    const nights = [sleepNight('2026-08-26'), sleepNight(day)];

    expect([...mainSleepByDay(nights).keys()]).toEqual(['2026-08-26', day]);
  });
});

describe('sleepSeries', () => {
  it('has a gap for a missing night and for one of unknown length', () => {
    const points = sleepSeries(
      [sleepNight('2026-08-25'), sleepNight('2026-08-27', { minutesAsleep: 437 })],
      dayKeys,
    );

    expect(points).toHaveLength(30);
    expect(points.slice(27).map((point) => point.value)).toEqual([null, null, 437]);
  });
});

describe('formatDuration', () => {
  it.each([
    [437, '7h 17m'],
    [420, '7h 0m'],
    [45, '45m'],
    [0, '0m'],
    [419.6, '7h 0m'],
    [59.7, '1h 0m'],
  ])('writes %s minutes as %s', (minutes, text) => {
    expect(formatDuration(minutes)).toBe(text);
  });
});
