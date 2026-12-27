import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import type { DailyHealth, GoogleHealthStatusResponse, SleepNight } from '../api/types';
import { rollingWindow } from '../lib/days';
import { dailyHealth } from '../testing/dailyHealth';
import { sleepNight } from '../testing/sleepNight';
import { TodayCard } from './TodayCard';

const today = new Date(2026, 7, 27);
const dayKeys = rollingWindow(today, 30);

const notConnected: GoogleHealthStatusResponse = {
  connected: false,
  status: null,
  lastSyncedAt: null,
};

function renderCard(
  days: DailyHealth[] | null,
  nights: SleepNight[] | null = [],
  syncStatus: GoogleHealthStatusResponse | null = notConnected,
) {
  return render(
    <TodayCard
      days={days}
      nights={nights}
      dayKeys={dayKeys}
      today={today}
      syncStatus={syncStatus}
    />,
  );
}

function stages(): string[] {
  return screen.queryAllByRole('listitem').map((item) => item.textContent ?? '');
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

  it('tells a connected owner without data when it will appear', () => {
    renderCard([], [], { connected: true, status: 'CONNECTED', lastSyncedAt: null });

    expect(
      screen.getByText('Connected. Data appears after the next hourly sync.'),
    ).toBeInTheDocument();
    expect(screen.queryByText(/connect your watch/i)).not.toBeInTheDocument();
  });

  it.each<[string, GoogleHealthStatusResponse | null]>([
    ['the watch must be reconnected', { ...notConnected, connected: true, status: 'NEEDS_RECONNECT' }],
    ['the status is unknown', null],
  ])('neither claims a connection nor asks for one when %s', (_name, syncStatus) => {
    renderCard([], [], syncStatus);

    expect(screen.getByText('No daily data yet.')).toBeInTheDocument();
  });

  it('does not ask to connect a watch when only other metrics have data', () => {
    renderCard([dailyHealth('2026-08-27', { vo2Max: 44 })]);

    expect(screen.queryByText(/connect your watch/i)).not.toBeInTheDocument();
    expect(screen.getByText(/no steps, resting heart rate/i)).toBeInTheDocument();
  });

  it("shows last night's time asleep with its stages", () => {
    renderCard([], [
      sleepNight('2026-08-27', {
        minutesAsleep: 437,
        minutesLight: 262,
        minutesDeep: 75,
        minutesRem: 100,
        minutesAwake: 38,
      }),
    ]);

    expect(screen.getByText('7h 17m').parentElement).not.toHaveTextContent('Aug');
    expect(stages()).toEqual([
      'Light sleep 4h 22m',
      'Deep sleep 1h 15m',
      'REM sleep 1h 40m',
      'Awake 38m',
    ]);
  });

  it('shows only the stages that were recorded', () => {
    renderCard([], [sleepNight('2026-08-27', { minutesAsleep: 437, minutesDeep: 0 })]);

    expect(stages()).toEqual(['Deep sleep 0m']);
  });

  it('shows the night rather than a nap on the same day', () => {
    renderCard([], [
      sleepNight('2026-08-27', { minutesAsleep: 40, mainSleep: false }),
      sleepNight('2026-08-27', { minutesAsleep: 437 }),
    ]);

    expect(screen.getByText('7h 17m')).toBeInTheDocument();
    expect(screen.queryByText('40m')).not.toBeInTheDocument();
  });

  it('dates an older night, passing over one of unknown length', () => {
    renderCard([], [
      sleepNight('2026-08-25', { minutesAsleep: 400 }),
      sleepNight('2026-08-27', { minutesDeep: 60 }),
    ]);

    expect(screen.getByText('6h 40m').parentElement).toHaveTextContent('Tue 25 Aug');
    expect(screen.queryByText('0m')).not.toBeInTheDocument();
    expect(stages()).toEqual([]);
  });

  it('does not say there is no daily data when only sleep has data', () => {
    renderCard([], [sleepNight('2026-08-27', { minutesAsleep: 437 })]);

    expect(screen.queryByText(/no daily data|no steps/i)).not.toBeInTheDocument();
  });

  it('does not ask to connect a watch when a sleep of unknown length was recorded', () => {
    renderCard([], [sleepNight('2026-08-27')]);

    expect(screen.queryByText(/connect your watch/i)).not.toBeInTheDocument();
    expect(screen.getByText(/no steps, resting heart rate/i)).toBeInTheDocument();
  });

  it.each([
    ['daily numbers are unavailable', null, []],
    ['sleep is unavailable', [], null],
  ])('renders nothing rather than claim there is no data when %s', (_name, days, nights) => {
    const { container } = renderCard(days, nights);

    expect(container).toBeEmptyDOMElement();
  });

  it('shows the daily numbers when sleep is unavailable', () => {
    renderCard([dailyHealth('2026-08-27', { steps: 6307 })], null);

    expect(screen.getByText('6,307')).toBeInTheDocument();
  });
});
