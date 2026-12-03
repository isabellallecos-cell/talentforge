import { Stage } from '../pipeline/pipeline.models';

export type InterviewFormat = 'video' | 'phone' | 'onsite';
export const FORMATS: InterviewFormat[] = ['video', 'phone', 'onsite'];
export const FORMAT_LABELS: Record<InterviewFormat, string> = {
  video: 'Video call',
  phone: 'Phone',
  onsite: 'On site',
};

/** Stages in which the server accepts a new interview (`InterviewService.SCHEDULABLE`). */
export const SCHEDULABLE_STAGES: Stage[] = ['screening', 'interview', 'offer'];

export interface PersonRef {
  id: string;
  displayName: string | null;
}

/** `InterviewResponse`: UTC instants plus the wall clock of `timeZone`. */
export interface Interview {
  id: string;
  candidate: { applicationId: string; fullName: string | null };
  jobTitle: string | null;
  title: string;
  format: InterviewFormat;
  location: string | null;
  startsAt: string;
  endsAt: string;
  timeZone: string;
  localStart: string;
  localEnd: string;
  durationMinutes: number;
  status: 'scheduled' | 'cancelled';
  interviewers: PersonRef[];
  createdBy: PersonRef;
  createdAt: string;
  cancellation: { reason: string; by: PersonRef; at: string } | null;
  version: number;
}

/** One clash from a 409 `scheduling_conflict`; local times are in the requested zone. */
export interface SchedulingConflict {
  reason: 'interviewer_busy' | 'candidate_busy';
  person: PersonRef | null;
  interviewId: string;
  startsAt: string;
  endsAt: string;
  localStart: string;
  localEnd: string;
}

export interface ScheduleRequest {
  title: string;
  format: InterviewFormat;
  location: string | null;
  startsAt: string;
  timeZone: string;
  durationMinutes: number;
  interviewerIds: string[];
}

/** What the scheduling form edits; date and time are local to `timeZone`. */
export interface ScheduleForm {
  title: string;
  format: InterviewFormat;
  location: string;
  date: string;
  time: string;
  timeZone: string;
  durationMinutes: number | null;
  interviewerIds: string[];
}

export type ScheduleErrors = Partial<Record<keyof ScheduleForm | 'startsAt', string>>;

export const DURATIONS = [15, 30, 45, 60, 90, 120, 180, 240, 480];

/** Zones offered first; the browser's own zone is always added. Any IANA zone works on the server. */
export const COMMON_TIME_ZONES = [
  'UTC',
  'Europe/London',
  'Europe/Madrid',
  'Europe/Berlin',
  'America/New_York',
  'America/Chicago',
  'America/Denver',
  'America/Los_Angeles',
  'America/Mexico_City',
  'America/Bogota',
  'America/Sao_Paulo',
  'Asia/Kolkata',
  'Asia/Singapore',
  'Asia/Tokyo',
  'Australia/Sydney',
];

/** The browser's IANA zone, or UTC when it is unknown or a bare offset. */
export function browserTimeZone(resolve: () => string | undefined = defaultZone): string {
  const zone = resolve();
  return zone && /^[A-Za-z]+(\/[A-Za-z0-9_+-]+)+$/.test(zone) ? zone : 'UTC';
}

function defaultZone(): string | undefined {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone;
  } catch {
    return undefined;
  }
}

export function timeZoneOptions(own: string): string[] {
  return COMMON_TIME_ZONES.includes(own) ? COMMON_TIME_ZONES : [own, ...COMMON_TIME_ZONES];
}

export function emptyForm(timeZone: string): ScheduleForm {
  return {
    title: '',
    format: 'video',
    location: '',
    date: '',
    time: '',
    timeZone,
    durationMinutes: 60,
    interviewerIds: [],
  };
}

/**
 * Mirrors the server's field rules so most mistakes show before sending.
 * Rules that need zone data or the server clock (clock changes, "in the
 * future") stay on the server and come back as 422 field errors.
 */
export function validateScheduleForm(form: ScheduleForm): ScheduleErrors {
  const errors: ScheduleErrors = {};
  const title = form.title.trim();
  if (title === '') {
    errors.title = 'Enter a title.';
  } else if (title.length > 120) {
    errors.title = 'Use at most 120 characters.';
  }
  if (form.format === 'onsite' && form.location.trim() === '') {
    errors.location = 'An on-site interview needs a location.';
  } else if (form.location.trim().length > 300) {
    errors.location = 'Use at most 300 characters.';
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(form.date)) {
    errors.date = 'Choose a date.';
  }
  if (!/^\d{2}:\d{2}$/.test(form.time)) {
    errors.time = 'Choose a start time.';
  }
  if (form.timeZone.trim() === '') {
    errors.timeZone = 'Choose a time zone.';
  }
  const minutes = form.durationMinutes;
  if (minutes === null || !Number.isInteger(minutes) || minutes < 15 || minutes > 480) {
    errors.durationMinutes = 'Choose 15 minutes to 8 hours.';
  }
  if (form.interviewerIds.length === 0) {
    errors.interviewerIds = 'Choose at least one interviewer.';
  } else if (form.interviewerIds.length > 5) {
    errors.interviewerIds = 'Choose at most 5 interviewers.';
  }
  return errors;
}

export function toScheduleRequest(form: ScheduleForm): ScheduleRequest {
  const location = form.location.trim();
  return {
    title: form.title.trim(),
    format: form.format,
    location: location === '' ? null : location,
    startsAt: `${form.date}T${form.time}`,
    timeZone: form.timeZone.trim(),
    durationMinutes: form.durationMinutes ?? 0,
    interviewerIds: [...form.interviewerIds],
  };
}

/** Maps the server's 422 field names onto the form ("startsAt" → date and time). */
export function serverFieldErrors(fields: { field: string; message: string }[]): ScheduleErrors {
  const errors: ScheduleErrors = {};
  for (const { field, message } of fields) {
    const key = field === 'startsAt' ? 'startsAt' : (field as keyof ScheduleErrors);
    errors[key] ??= capitalize(message);
  }
  return errors;
}

/** Reads the clashes from a 409 body; anything malformed is dropped. */
export function readConflicts(body: unknown): SchedulingConflict[] {
  if (typeof body !== 'object' || body === null) {
    return [];
  }
  const { code, conflicts } = body as { code?: unknown; conflicts?: unknown };
  if (code !== 'scheduling_conflict' || !Array.isArray(conflicts)) {
    return [];
  }
  return conflicts.filter(
    (c): c is SchedulingConflict =>
      typeof c === 'object' &&
      c !== null &&
      (c.reason === 'interviewer_busy' || c.reason === 'candidate_busy') &&
      typeof c.localStart === 'string' &&
      typeof c.localEnd === 'string',
  );
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/**
 * "10 Feb 2027, 09:00–10:00" from server local times (`2027-02-10T09:00:00`).
 * Formatted from the strings themselves, never through the browser's zone.
 */
export function formatLocalRange(localStart: string, localEnd: string): string {
  const start = parseLocal(localStart);
  const end = parseLocal(localEnd);
  if (!start || !end) {
    return `${localStart} – ${localEnd}`;
  }
  const day = (p: LocalParts) => `${Number(p.day)} ${MONTHS[Number(p.month) - 1]} ${p.year}`;
  return start.date === end.date
    ? `${day(start)}, ${start.time}–${end.time}`
    : `${day(start)}, ${start.time} – ${day(end)}, ${end.time}`;
}

interface LocalParts {
  date: string;
  year: string;
  month: string;
  day: string;
  time: string;
}

function parseLocal(value: string): LocalParts | null {
  const m = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}:\d{2})/.exec(value);
  return m ? { date: `${m[1]}-${m[2]}-${m[3]}`, year: m[1], month: m[2], day: m[3], time: m[4] } : null;
}

/** A sentence per clash, e.g. "Sam Rivera already has an interview on 10 Feb 2027, 09:00–10:00." */
export function describeConflict(conflict: SchedulingConflict): string {
  const when = formatLocalRange(conflict.localStart, conflict.localEnd);
  if (conflict.reason === 'candidate_busy') {
    return `The candidate already has an interview on ${when}.`;
  }
  return `${conflict.person?.displayName ?? 'An interviewer'} already has an interview on ${when}.`;
}

function capitalize(message: string): string {
  const text = message.charAt(0).toUpperCase() + message.slice(1);
  return text.endsWith('.') ? text : `${text}.`;
}
