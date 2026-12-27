import type { DailyHealth } from '../api/types';

/** Test fixture: a day on which only the given numbers were recorded. */
export function dailyHealth(date: string, numbers: Partial<DailyHealth> = {}): DailyHealth {
  return {
    date,
    steps: null,
    distanceKm: null,
    caloriesKcal: null,
    restingHeartRate: null,
    heartRateAvg: null,
    heartRateMin: null,
    heartRateMax: null,
    hrvMs: null,
    oxygenSaturationPct: null,
    respiratoryRate: null,
    sleepTemperatureC: null,
    vo2Max: null,
    ...numbers,
  };
}
