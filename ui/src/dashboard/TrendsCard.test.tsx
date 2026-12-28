import { render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { DailyHealth, SleepNight } from '../api/types';
import { rollingWindow } from '../lib/days';
import { dailyHealth } from '../testing/dailyHealth';
import { sleepNight } from '../testing/sleepNight';
import { TrendsCard } from './TrendsCard';

const dayKeys = rollingWindow(new Date(2026, 7, 27), 30);

function renderCard(days: DailyHealth[], nights: SleepNight[] = []) {
  return render(<TrendsCard days={days} nights={nights} dayKeys={dayKeys} />);
}

function slotsOf(chart: HTMLElement): HTMLElement[] {
  return within(chart).getAllByTestId('trend-day');
}

function markOf(slot: HTMLElement): HTMLElement {
  return slot.firstElementChild as HTMLElement;
}

describe('TrendsCard', () => {
  it('draws one 30-slot chart per metric with data, and none for the others', () => {
    renderCard([dailyHealth('2026-08-27', { steps: 5000, hrvMs: 40 })]);

    const charts = screen.getAllByRole('img');
    expect(charts).toHaveLength(2);
    charts.forEach((chart) => expect(slotsOf(chart)).toHaveLength(30));
    expect(screen.getByRole('heading', { name: 'Steps' })).toBeInTheDocument();
    expect(
      screen.getByRole('heading', { name: 'Heart rate variability (ms)' }),
    ).toBeInTheDocument();
  });

  it('marks missing days as empty, but not a day with a real zero', () => {
    renderCard([dailyHealth('2026-08-26', { steps: 0 }), dailyHealth('2026-08-27', { steps: 5000 })]);

    const slots = slotsOf(screen.getByRole('img'));
    expect(slots.filter((slot) => slot.dataset.empty === 'true')).toHaveLength(28);
    expect(slots[28]).toHaveAttribute('data-empty', 'false');
    expect(slots[28]).toHaveAttribute('title', 'Wed 26 Aug: 0');
    expect(slots[27]).toHaveAttribute('title', 'Tue 25 Aug: no data');
  });

  it('draws steps as bars from zero', () => {
    renderCard([dailyHealth('2026-08-26', { steps: 2500 }), dailyHealth('2026-08-27', { steps: 5000 })]);

    const slots = slotsOf(screen.getByRole('img'));
    expect(markOf(slots[28])).toHaveStyle({ height: '50%' });
    expect(markOf(slots[29])).toHaveStyle({ height: '100%' });
  });

  it('places heart dots between the lowest and highest value', () => {
    renderCard([
      dailyHealth('2026-08-25', { restingHeartRate: 60 }),
      dailyHealth('2026-08-26', { restingHeartRate: 55 }),
      dailyHealth('2026-08-27', { restingHeartRate: 65 }),
    ]);

    const slots = slotsOf(screen.getByRole('img'));
    const positions = slots.slice(27).map((slot) =>
      markOf(slot).style.getPropertyValue('--position'),
    );
    expect(positions).toEqual(['0.5', '0', '1']);
  });

  it('prints the latest value with its date, and the low and high', () => {
    renderCard([
      dailyHealth('2026-08-20', { oxygenSaturationPct: 95 }),
      dailyHealth('2026-08-21', { oxygenSaturationPct: 98.2 }),
      dailyHealth('2026-08-25', { oxygenSaturationPct: 96.5 }),
    ]);

    expect(screen.getByText('96.5')).toBeInTheDocument();
    expect(screen.getByText('Tue 25 Aug')).toBeInTheDocument();
    expect(screen.getByText('Low 95.0 · High 98.2')).toBeInTheDocument();
    expect(
      screen.getByRole('img', {
        name: 'Blood oxygen (%), last 30 days: low 95.0, high 98.2, latest 96.5 on Tue 25 Aug, 27 days without data',
      }),
    ).toBeInTheDocument();
  });

  it.each([
    ['a single day', [dailyHealth('2026-08-27', { hrvMs: 40 })]],
    ['the same value every day', dayKeys.map((key) => dailyHealth(key, { hrvMs: 40 }))],
    // Both print as 40, so drawing them apart would show a change the numbers deny.
    [
      'values that print the same',
      [dailyHealth('2026-08-26', { hrvMs: 39.8 }), dailyHealth('2026-08-27', { hrvMs: 40.3 })],
    ],
  ])('centres the dots for %s', (_name, days) => {
    renderCard(days);

    slotsOf(screen.getByRole('img'))
      .filter((slot) => slot.dataset.empty === 'false')
      .forEach((slot) =>
        expect(markOf(slot).style.getPropertyValue('--position')).toBe('0.5'),
      );
  });

  it('draws flat bars when every value is zero', () => {
    renderCard([dailyHealth('2026-08-27', { steps: 0 })]);

    expect(markOf(slotsOf(screen.getByRole('img'))[29])).toHaveStyle({ height: '0%' });
  });

  it("charts the daily average heart rate with the day's range in the hover text", () => {
    renderCard([
      dailyHealth('2026-08-26', { heartRateAvg: 70 }),
      dailyHealth('2026-08-27', { heartRateAvg: 72.4, heartRateMin: 51, heartRateMax: 143 }),
    ]);

    const slots = slotsOf(screen.getByRole('img', { name: /^Average heart rate \(bpm\)/ }));
    expect(slots[28]).toHaveAttribute('title', 'Wed 26 Aug: 70');
    expect(slots[29]).toHaveAttribute('title', 'Thu 27 Aug: 72 (lowest 51, highest 143)');
  });

  it('renders nothing when there is no data', () => {
    const { container } = renderCard([]);

    expect(container).toBeEmptyDOMElement();
  });

  it.each([
    [0, dayKeys],
    [1, dayKeys.slice(1)],
  ])('says in the chart label that %s days have no data', (missing, recorded) => {
    renderCard(recorded.map((key) => dailyHealth(key, { steps: 100 })));

    expect(screen.getByRole('img').getAttribute('aria-label')).toMatch(
      new RegExp(`, ${missing} ${missing === 1 ? 'day' : 'days'} without data$`),
    );
  });

  it('charts time asleep as bars from zero, with gaps for missing nights', () => {
    renderCard([], [
      sleepNight('2026-08-25', { minutesAsleep: 219 }),
      sleepNight('2026-08-26'),
      sleepNight('2026-08-27', { minutesAsleep: 40, mainSleep: false }),
      sleepNight('2026-08-27', { minutesAsleep: 438 }),
    ]);

    const chart = screen.getByRole('img', { name: /^Time asleep, last 30 days/ });
    const slots = slotsOf(chart);
    expect(slots.filter((slot) => slot.dataset.empty === 'true')).toHaveLength(28);
    expect(slots[28]).toHaveAttribute('title', 'Wed 26 Aug: no data');
    expect(slots[29]).toHaveAttribute('title', 'Thu 27 Aug: 7h 18m');
    expect(markOf(slots[27])).toHaveStyle({ height: '50%' });
    expect(markOf(slots[29])).toHaveStyle({ height: '100%' });
    expect(screen.getByText('7h 18m')).toBeInTheDocument();
    expect(screen.getByText('Low 3h 39m · High 7h 18m')).toBeInTheDocument();
  });
});
