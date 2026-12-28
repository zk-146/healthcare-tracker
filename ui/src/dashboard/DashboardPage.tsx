import { useState } from 'react';
import { type ApiClient } from '../api/client';
import {
  getDailyHealth,
  getDailySummary,
  getSleep,
  getSyncStatus,
  listActivities,
} from '../api/endpoints';
import type {
  ActivityResponse,
  DailyHealth,
  GoogleHealthStatusResponse,
  SleepNight,
  SummaryResponse,
} from '../api/types';
import { bucketByDay, dayKeyOf, rollingWindow, type DayBucket } from '../lib/days';
import { hasAnyNumber } from '../lib/metrics';
import { useLoadable } from '../lib/useLoadable';
import { ErrorNote } from '../ui/ErrorNote';
import { Skeleton } from '../ui/Skeleton';
import { FreshnessCard } from './FreshnessCard';
import { LatestDayCard } from './LatestDayCard';
import { MilestonesCard } from './MilestonesCard';
import { RecentDaysList } from './RecentDaysList';
import { SevenDayChart } from './SevenDayChart';
import { StreakHero } from './StreakHero';
import { SummaryDetailsCard } from './SummaryDetailsCard';
import { TodayCard } from './TodayCard';
import { TrendsCard } from './TrendsCard';

const LOOKBACK_DAYS = 30; // fetch window: wide enough to find the newest row even when stale
const CHART_DAYS = 7;     // display window: what the chart and recent-days list show

interface DashboardPageProps {
  api: ApiClient;
  /** Injectable for tests; defaults to now. */
  today?: Date;
}

export function DashboardPage({ api, today = new Date() }: DashboardPageProps) {
  const [syncReloadKey, setSyncReloadKey] = useState(0);
  const lookbackKeys = rollingWindow(today, LOOKBACK_DAYS);
  const chartKeys = lookbackKeys.slice(-CHART_DAYS);
  const from = lookbackKeys[0];
  const to = lookbackKeys[lookbackKeys.length - 1];

  const summary = useLoadable<SummaryResponse>(() => getDailySummary(api), [api]);
  const activities = useLoadable<ActivityResponse[]>(
    () =>
      listActivities(api, from, to).then((page) => {
        if (page.totalElements > page.content.length) {
          throw new Error(
            `Activity data was truncated: ${page.totalElements} rows exist for this window but only ${page.content.length} were loaded.`,
          );
        }
        return page.content;
      }),
    [api, from, to],
  );
  const dailyHealth = useLoadable<DailyHealth[]>(
    () => getDailyHealth(api, from, to),
    [api, from, to],
  );
  const sleep = useLoadable<SleepNight[]>(() => getSleep(api, from, to), [api, from, to]);
  const sync = useLoadable<GoogleHealthStatusResponse>(
    () => getSyncStatus(api),
    [api, syncReloadKey],
  );

  const days = dailyHealth.state === 'ready' ? dailyHealth.value : null;
  const syncStatus = sync.state === 'ready' ? sync.value : null;
  const nights = sleep.state === 'ready' ? sleep.value : null;
  // Daily rows are whole-day totals, so beside them the activity cards must say they count only
  // workouts. Without them the activity rows may be imported whole days, and the titles stay.
  const workoutsOnly = days !== null && days.length > 0;

  const lookbackBuckets: DayBucket[] =
    activities.state === 'ready' ? bucketByDay(activities.value, lookbackKeys) : [];
  const chartBuckets: DayBucket[] =
    activities.state === 'ready' ? bucketByDay(activities.value, chartKeys) : [];

  const latestDayKey =
    activities.state === 'ready' && activities.value.length > 0
      ? activities.value
          .map((activity) => dayKeyOf(activity.startedAt))
          .sort((a, b) => a.localeCompare(b))
          .at(-1) ?? null
      : null;

  // Daily numbers and sleep are newer than the last workout on most days.
  const newestDataDayKey =
    [
      latestDayKey,
      ...(days ?? []).filter(hasAnyNumber).map((day) => day.date),
      ...(nights ?? []).map((night) => night.wakeDate),
    ]
      .filter((dayKey) => dayKey !== null)
      .sort((a, b) => a.localeCompare(b))
      .at(-1) ?? null;

  const latestBucket = lookbackBuckets.find((bucket) => bucket.dayKey === latestDayKey) ?? null;

  return (
    <>
      {summary.state === 'loading' && <Skeleton height={150} />}
      {summary.state === 'error' && <ErrorNote message={summary.message} />}
      {summary.state === 'ready' && <StreakHero streakDays={summary.value.streakDays} />}

      <MilestonesCard api={api} />

      {dailyHealth.state === 'loading' && sleep.state === 'loading' ? (
        <Skeleton height={120} />
      ) : (
        <>
          {dailyHealth.state === 'error' && (
            <ErrorNote message={`Daily numbers: ${dailyHealth.message}`} />
          )}
          {sleep.state === 'error' && <ErrorNote message={`Sleep: ${sleep.message}`} />}
          <TodayCard
            days={days}
            nights={nights}
            dayKeys={lookbackKeys}
            today={today}
            syncStatus={syncStatus}
          />
        </>
      )}

      {activities.state === 'loading' && <Skeleton height={110} />}
      {activities.state === 'error' && <ErrorNote message={activities.message} />}
      {activities.state === 'ready' && (
        <>
          <LatestDayCard bucket={latestBucket} workoutsOnly={workoutsOnly} />
          <SevenDayChart buckets={chartBuckets} workoutsOnly={workoutsOnly} />
          <RecentDaysList buckets={chartBuckets} workoutsOnly={workoutsOnly} />
        </>
      )}

      <TrendsCard days={days ?? []} nights={nights ?? []} dayKeys={lookbackKeys} />

      <SummaryDetailsCard api={api} />

      {sync.state !== 'loading' && (
        <FreshnessCard
          api={api}
          latestDayKey={newestDataDayKey}
          today={today}
          status={syncStatus}
          syncError={sync.state === 'error'}
          onDisconnected={() => setSyncReloadKey((current) => current + 1)}
        />
      )}
    </>
  );
}
