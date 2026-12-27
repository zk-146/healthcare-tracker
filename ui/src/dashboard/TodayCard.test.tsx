import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { DailyHealth } from '../api/types';
import { rollingWindow } from '../lib/days';
import { dailyHealth } from '../testing/dailyHealth';
import { TodayCard } from './TodayCard';

const today = new Date(2026, 7, 27);
const dayKeys = rollingWindow(today, 30);

function renderCard(days: DailyHealth[]) {
  render(<TodayCard days={days} dayKeys={dayKeys} today={today} />);
}

describe('TodayCard', () => {
  it("shows today's steps, resting heart rate and heart rate variability without dates", () => {
    renderCard([dailyHealth('2026-08-27', { steps: 6307, restingHeartRate: 58, hrvMs: 41.6 })]);

    expect(screen.getByRole('heading', { name: 'Today' })).toBeInTheDocument();
    expect(screen.getByText('6,307')).toBeInTheDocument();
    expect(screen.getByText('58')).toBeInTheDocument();
    expect(screen.getByText('42')).toBeInTheDocument();
    expect(screen.queryByText(/Aug/)).not.toBeInTheDocument();
  });

  it('labels an older value with its date', () => {
    renderCard([dailyHealth('2026-08-25', { hrvMs: 40 }), dailyHealth('2026-08-27', { steps: 100 })]);

    expect(screen.getByText('40').parentElement).toHaveTextContent('Tue 25 Aug');
    expect(screen.getByText('100').parentElement).not.toHaveTextContent('Aug');
  });

  it('omits a metric that was never recorded, and shows a real zero', () => {
    renderCard([dailyHealth('2026-08-27', { steps: 0 })]);

    expect(screen.getByText('0')).toBeInTheDocument();
    expect(screen.queryByText(/heart rate/i)).not.toBeInTheDocument();
  });

  it.each([
    ['no days', []],
    ['only days without numbers', [dailyHealth('2026-08-27')]],
  ])('says so when there is no data at all: %s', (_name, days) => {
    renderCard(days);

    expect(
      screen.getByText('No daily data yet. Connect your watch to start.'),
    ).toBeInTheDocument();
  });

  it('does not ask to connect a watch when only other metrics have data', () => {
    renderCard([dailyHealth('2026-08-27', { vo2Max: 44 })]);

    expect(screen.queryByText(/connect your watch/i)).not.toBeInTheDocument();
    expect(screen.getByText(/no steps, resting heart rate/i)).toBeInTheDocument();
  });
});
