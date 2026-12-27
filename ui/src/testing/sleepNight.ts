import type { SleepNight } from '../api/types';

/** Test fixture: a main sleep ending on the given day, with only the given numbers recorded. */
export function sleepNight(wakeDate: string, fields: Partial<SleepNight> = {}): SleepNight {
  return {
    startedAt: `${wakeDate}T00:00:00`,
    endedAt: `${wakeDate}T08:00:00`,
    wakeDate,
    minutesAsleep: null,
    minutesAwake: null,
    minutesLight: null,
    minutesDeep: null,
    minutesRem: null,
    mainSleep: true,
    ...fields,
  };
}
