import { describe, expect, it } from 'vitest';

import {
  FunnelReport,
  formatHours,
  formatPercent,
  matchingPreset,
  parseIsoDate,
  presetRange,
  rangeDays,
  rangeFromQuery,
  rangeProblem,
  summarizeExits,
  toCurrentStages,
  toFunnelRows,
} from './funnel.models';

// The example from docs/reports.md.
const REPORT: FunnelReport = {
  range: { from: '2026-11-01', to: '2026-11-30', timeZone: 'UTC' },
  posting: null,
  applications: 6,
  funnel: [
    { stage: 'submitted', reached: 6, conversionFromPrevious: null, rateFromSubmitted: 1.0, timeToReach: null },
    { stage: 'screening', reached: 5, conversionFromPrevious: 0.8333, rateFromSubmitted: 0.8333,
      timeToReach: { samples: 5, medianHours: 24.0, p90Hours: 24.0 } },
    { stage: 'interview', reached: 3, conversionFromPrevious: 0.6, rateFromSubmitted: 0.5,
      timeToReach: { samples: 3, medianHours: 72.0, p90Hours: 96.0 } },
    { stage: 'offer', reached: 1, conversionFromPrevious: 0.3333, rateFromSubmitted: 0.1667,
      timeToReach: { samples: 1, medianHours: 240.0, p90Hours: 240.0 } },
    { stage: 'hired', reached: 1, conversionFromPrevious: 1.0, rateFromSubmitted: 0.1667,
      timeToReach: { samples: 1, medianHours: 432.0, p90Hours: 432.0 } },
  ],
  currentStages: { submitted: 1, screening: 1, interview: 1, offer: 0, hired: 1, rejected: 1, withdrawn: 1 },
  exits: [
    { fromStage: 'submitted', rejected: 0, withdrawn: 0 },
    { fromStage: 'screening', rejected: 0, withdrawn: 1 },
    { fromStage: 'interview', rejected: 1, withdrawn: 0 },
    { fromStage: 'offer', rejected: 0, withdrawn: 0 },
  ],
  generatedAt: '2026-12-08T18:30:00Z',
};

const NOW = new Date('2026-12-08T23:30:00Z');

describe('dates', () => {
  it('accepts real calendar dates only', () => {
    expect(parseIsoDate('2026-02-28')).not.toBeNull();
    expect(parseIsoDate('2024-02-29')).not.toBeNull();
    expect(parseIsoDate('2026-02-29')).toBeNull();
    expect(parseIsoDate('2026-13-01')).toBeNull();
    expect(parseIsoDate('2026-1-01')).toBeNull();
    expect(parseIsoDate('')).toBeNull();
    expect(parseIsoDate(undefined)).toBeNull();
  });

  it('counts presets in UTC days ending today, both ends included', () => {
    expect(presetRange(90, NOW)).toEqual({ from: '2026-09-10', to: '2026-12-08' });
    expect(presetRange(30, new Date('2026-12-09T00:30:00+02:00'))).toEqual({ from: '2026-11-09', to: '2026-12-08' });
    expect(rangeDays(presetRange(365, NOW))).toBe(365);
  });

  it('mirrors the API range rules', () => {
    expect(rangeProblem('2026-11-01', '2026-11-01')).toBeNull();
    expect(rangeProblem('2026-12-02', '2026-12-01')).toMatch(/not be after/);
    expect(rangeProblem('2025-12-08', '2026-12-08')).toBeNull(); // 366 days
    expect(rangeProblem('2025-12-07', '2026-12-08')).toMatch(/366/); // 367 days
    expect(rangeProblem('2024-01-01', '2024-12-31')).toBeNull(); // leap year: 366
    expect(rangeProblem('2023-12-31', '2024-12-31')).toMatch(/366/); // 367
    expect(rangeProblem('', '2026-12-08')).toMatch(/both dates/);
  });

  it('uses a valid URL range and falls back to 90 days otherwise', () => {
    expect(rangeFromQuery('2026-11-01', '2026-11-30', NOW)).toEqual({
      range: { from: '2026-11-01', to: '2026-11-30' },
      fromUrl: true,
      ignored: false,
    });
    expect(rangeFromQuery(undefined, undefined, NOW)).toEqual({
      range: { from: '2026-09-10', to: '2026-12-08' },
      fromUrl: false,
      ignored: false,
    });
    expect(rangeFromQuery('2026-11-01', undefined, NOW).ignored).toBe(true);
    expect(rangeFromQuery('2026-12-01', '2026-11-01', NOW).ignored).toBe(true);
    expect(rangeFromQuery('2020-01-01', '2026-11-01', NOW).range.to).toBe('2026-12-08');
  });

  it('marks the preset that matches the range exactly', () => {
    expect(matchingPreset(presetRange(30, NOW), NOW)).toBe('30d');
    expect(matchingPreset({ from: '2026-11-01', to: '2026-11-30' }, NOW)).toBeNull();
  });
});

describe('formatting', () => {
  it('shows fractions as percentages with one decimal', () => {
    expect(formatPercent(0.8333)).toBe('83.3%');
    expect(formatPercent(1)).toBe('100.0%');
    expect(formatPercent(0)).toBe('0.0%');
    expect(formatPercent(null)).toBe('–');
  });

  it('shows hours below two days and days from then on', () => {
    expect(formatHours(24)).toBe('24 h');
    expect(formatHours(0.5)).toBe('0.5 h');
    expect(formatHours(47.9)).toBe('47.9 h');
    expect(formatHours(48)).toBe('2 days');
    expect(formatHours(84)).toBe('3.5 days');
    expect(formatHours(null)).toBe('–');
  });
});

describe('toFunnelRows', () => {
  it('turns the documented example into rows with drop-off', () => {
    const rows = toFunnelRows(REPORT);
    expect(rows.map((r) => [r.stage, r.reached, r.rate, r.conversion, r.lostFromPrevious])).toEqual([
      ['submitted', 6, '100.0%', '–', null],
      ['screening', 5, '83.3%', '83.3%', 1],
      ['interview', 3, '50.0%', '60.0%', 2],
      ['offer', 1, '16.7%', '33.3%', 2],
      ['hired', 1, '16.7%', '100.0%', 0],
    ]);
    expect(rows[2]).toMatchObject({ median: '3 days', p90: '4 days', samples: 3 });
    expect(rows[0]).toMatchObject({ median: '–', samples: null, barPercent: 100 });
    expect(rows[3].barPercent).toBeCloseTo(16.667, 2);
  });

  it('keeps pipeline order and fills missing steps with zero', () => {
    const shuffled: FunnelReport = { ...REPORT, funnel: [REPORT.funnel[4], REPORT.funnel[0]] };
    const rows = toFunnelRows(shuffled);
    expect(rows.map((r) => r.stage)).toEqual(['submitted', 'screening', 'interview', 'offer', 'hired']);
    expect(rows[1]).toMatchObject({ reached: 0, rate: '–', conversion: '–' });
  });

  it('draws no bars for an empty cohort', () => {
    const empty: FunnelReport = {
      ...REPORT,
      applications: 0,
      funnel: REPORT.funnel.map((step) => ({
        ...step,
        reached: 0,
        conversionFromPrevious: null,
        rateFromSubmitted: null,
        timeToReach: null,
      })),
    };
    expect(toFunnelRows(empty).every((r) => r.barPercent === 0 && r.rate === '–')).toBe(true);
  });
});

describe('current stages and exits', () => {
  it('lists every stage, zeros included', () => {
    const current = toCurrentStages({ ...REPORT, currentStages: { hired: 2 } });
    expect(current.map((c) => c.stage)).toEqual([
      'submitted', 'screening', 'interview', 'offer', 'hired', 'rejected', 'withdrawn',
    ]);
    expect(current.find((c) => c.stage === 'hired')!.count).toBe(2);
    expect(current.find((c) => c.stage === 'offer')!.count).toBe(0);
  });

  it('keeps only stages someone left and totals them', () => {
    expect(summarizeExits(REPORT)).toEqual({
      rows: [
        { stage: 'screening', label: 'Screening', rejected: 0, withdrawn: 1 },
        { stage: 'interview', label: 'Interview', rejected: 1, withdrawn: 0 },
      ],
      rejected: 1,
      withdrawn: 1,
    });
  });
});
