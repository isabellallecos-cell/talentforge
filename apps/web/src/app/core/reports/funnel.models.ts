/**
 * Recruiting funnel (`GET /v1/organizations/{id}/reports/funnel`).
 * Aggregates only: the response never names an applicant.
 */
export const FUNNEL_STAGES = ['submitted', 'screening', 'interview', 'offer', 'hired'] as const;
export type FunnelStage = (typeof FUNNEL_STAGES)[number];

export interface TimeToReach {
  samples: number;
  medianHours: number;
  p90Hours: number;
}

export interface FunnelStep {
  stage: FunnelStage;
  reached: number;
  conversionFromPrevious: number | null;
  rateFromSubmitted: number | null;
  timeToReach: TimeToReach | null;
}

export interface FunnelExit {
  fromStage: FunnelStage;
  rejected: number;
  withdrawn: number;
}

export interface FunnelReport {
  range: { from: string; to: string; timeZone: string };
  posting: { id: string; title: string } | null;
  applications: number;
  funnel: FunnelStep[];
  currentStages: Record<string, number>;
  exits: FunnelExit[];
  generatedAt: string;
}

/** Mirrors `FunnelReportService`: both ends included, at most 366 days. */
export const MAX_RANGE_DAYS = 366;
export const DEFAULT_RANGE_DAYS = 90;

export interface DateRange {
  from: string;
  to: string;
}

export interface RangePreset {
  key: string;
  label: string;
  days: number;
}

export const RANGE_PRESETS: RangePreset[] = [
  { key: '30d', label: 'Last 30 days', days: 30 },
  { key: '90d', label: 'Last 90 days', days: 90 },
  { key: '365d', label: 'Last 365 days', days: 365 },
];

const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;
const DAY_MS = 86_400_000;

/** `YYYY-MM-DD` that is a real calendar date, as epoch days; otherwise null. */
export function parseIsoDate(value: string | null | undefined): number | null {
  if (!value || !ISO_DATE.test(value)) {
    return null;
  }
  const ms = Date.parse(`${value}T00:00:00Z`);
  if (Number.isNaN(ms) || new Date(ms).toISOString().slice(0, 10) !== value) {
    return null;
  }
  return Math.round(ms / DAY_MS);
}

export function formatIsoDate(epochDay: number): string {
  return new Date(epochDay * DAY_MS).toISOString().slice(0, 10);
}

/** Today's date at UTC, the time zone the report counts days in. */
export function todayUtc(now: Date): string {
  return now.toISOString().slice(0, 10);
}

/** The last `days` days ending today (UTC), both ends included. */
export function presetRange(days: number, now: Date): DateRange {
  const to = parseIsoDate(todayUtc(now))!;
  return { from: formatIsoDate(to - days + 1), to: formatIsoDate(to) };
}

/** Number of days in a range, both ends included. */
export function rangeDays(range: DateRange): number {
  return parseIsoDate(range.to)! - parseIsoDate(range.from)! + 1;
}

/** Problem with a chosen range, in words, or null when the API will accept it. */
export function rangeProblem(from: string, to: string): string | null {
  const start = parseIsoDate(from);
  const end = parseIsoDate(to);
  if (start === null || end === null) {
    return 'Enter both dates.';
  }
  if (start > end) {
    return 'The start date must not be after the end date.';
  }
  if (end - start + 1 > MAX_RANGE_DAYS) {
    return `Choose at most ${MAX_RANGE_DAYS} days.`;
  }
  return null;
}

/**
 * The range from the URL (`?from=&to=`) if the API would accept it,
 * otherwise the last 90 days. A half-given range falls back as a whole so the
 * page never shows a period the user did not ask for.
 */
export function rangeFromQuery(from: string | null | undefined, to: string | null | undefined, now: Date): {
  range: DateRange;
  fromUrl: boolean;
  ignored: boolean;
} {
  if (from && to && rangeProblem(from, to) === null) {
    return { range: { from, to }, fromUrl: true, ignored: false };
  }
  return { range: presetRange(DEFAULT_RANGE_DAYS, now), fromUrl: false, ignored: !!(from || to) };
}

/** Preset matching the range exactly (ending today), for the selected button. */
export function matchingPreset(range: DateRange, now: Date): string | null {
  const preset = RANGE_PRESETS.find((p) => {
    const candidate = presetRange(p.days, now);
    return candidate.from === range.from && candidate.to === range.to;
  });
  return preset?.key ?? null;
}

export const FUNNEL_STAGE_LABELS: Record<FunnelStage, string> = {
  submitted: 'Submitted',
  screening: 'Screening',
  interview: 'Interview',
  offer: 'Offer',
  hired: 'Hired',
};

/** Fraction → `83.3%`; null → `–`. */
export function formatPercent(fraction: number | null | undefined): string {
  if (fraction === null || fraction === undefined || !Number.isFinite(fraction)) {
    return '–';
  }
  return `${(Math.round(fraction * 1000) / 10).toFixed(1)}%`;
}

/** Hours → `18 h` under two days, `3.5 days` from two days on. */
export function formatHours(hours: number | null | undefined): string {
  if (hours === null || hours === undefined || !Number.isFinite(hours)) {
    return '–';
  }
  if (hours < 48) {
    const rounded = Math.round(hours * 10) / 10;
    return `${Number.isInteger(rounded) ? rounded.toFixed(0) : rounded.toFixed(1)} h`;
  }
  const days = Math.round((hours / 24) * 10) / 10;
  return `${Number.isInteger(days) ? days.toFixed(0) : days.toFixed(1)} days`;
}

export interface FunnelRow {
  stage: FunnelStage;
  label: string;
  reached: number;
  /** Bar width as a share of the cohort, 0–100. */
  barPercent: number;
  rate: string;
  conversion: string;
  median: string;
  p90: string;
  samples: number | null;
  /** Applications that reached the previous step but not this one. */
  lostFromPrevious: number | null;
}

/** One row per step in pipeline order, whatever order the API sent. */
export function toFunnelRows(report: FunnelReport): FunnelRow[] {
  const byStage = new Map(report.funnel.map((step) => [step.stage, step]));
  let previous: number | null = null;
  return FUNNEL_STAGES.map((stage) => {
    const step = byStage.get(stage);
    const reached = step?.reached ?? 0;
    const row: FunnelRow = {
      stage,
      label: FUNNEL_STAGE_LABELS[stage],
      reached,
      barPercent: report.applications > 0 ? Math.min(100, (reached / report.applications) * 100) : 0,
      rate: formatPercent(step?.rateFromSubmitted ?? null),
      conversion: stage === 'submitted' ? '–' : formatPercent(step?.conversionFromPrevious ?? null),
      median: formatHours(step?.timeToReach?.medianHours ?? null),
      p90: formatHours(step?.timeToReach?.p90Hours ?? null),
      samples: step?.timeToReach?.samples ?? null,
      lostFromPrevious: previous === null ? null : Math.max(0, previous - reached),
    };
    previous = reached;
    return row;
  });
}

export const CURRENT_STAGE_ORDER = [...FUNNEL_STAGES, 'rejected', 'withdrawn'] as const;

const CURRENT_LABELS: Record<(typeof CURRENT_STAGE_ORDER)[number], string> = {
  ...FUNNEL_STAGE_LABELS,
  rejected: 'Rejected',
  withdrawn: 'Withdrawn',
};

/** Where the cohort is now, every stage listed (zeros included). */
export function toCurrentStages(report: FunnelReport): { stage: string; label: string; count: number }[] {
  return CURRENT_STAGE_ORDER.map((stage) => ({
    stage,
    label: CURRENT_LABELS[stage],
    count: report.currentStages[stage] ?? 0,
  }));
}

/** Exits with at least one application, plus totals for the summary line. */
export function summarizeExits(report: FunnelReport): {
  rows: { stage: FunnelStage; label: string; rejected: number; withdrawn: number }[];
  rejected: number;
  withdrawn: number;
} {
  const rows = report.exits
    .filter((exit) => exit.rejected + exit.withdrawn > 0)
    .map((exit) => ({
      stage: exit.fromStage,
      label: FUNNEL_STAGE_LABELS[exit.fromStage] ?? exit.fromStage,
      rejected: exit.rejected,
      withdrawn: exit.withdrawn,
    }));
  return {
    rows,
    rejected: report.exits.reduce((sum, exit) => sum + exit.rejected, 0),
    withdrawn: report.exits.reduce((sum, exit) => sum + exit.withdrawn, 0),
  };
}

/**
 * Small cohorts let a reader guess individual outcomes; the page says so
 * instead of hiding numbers the role may already see on the board.
 */
export const SMALL_COHORT = 5;
