import { describe, expect, it } from 'vitest';

import {
  ScheduleForm,
  SchedulingConflict,
  browserTimeZone,
  describeConflict,
  emptyForm,
  formatLocalRange,
  readConflicts,
  serverFieldErrors,
  timeZoneOptions,
  toScheduleRequest,
  validateScheduleForm,
} from './interviews.models';

function form(overrides: Partial<ScheduleForm> = {}): ScheduleForm {
  return {
    ...emptyForm('Europe/Madrid'),
    title: 'Technical interview',
    date: '2027-02-10',
    time: '09:00',
    interviewerIds: ['u1'],
    ...overrides,
  };
}

const clash: SchedulingConflict = {
  reason: 'interviewer_busy',
  person: { id: 'u1', displayName: 'Sam Rivera' },
  interviewId: 'i1',
  startsAt: '2027-02-10T08:00:00Z',
  endsAt: '2027-02-10T09:00:00Z',
  localStart: '2027-02-10T09:00:00',
  localEnd: '2027-02-10T10:00:00',
};

describe('validateScheduleForm', () => {
  it('accepts a complete form', () => {
    expect(validateScheduleForm(form())).toEqual({});
  });

  it('mirrors the server rules', () => {
    expect(validateScheduleForm(form({ title: '  ' })).title).toBe('Enter a title.');
    expect(validateScheduleForm(form({ title: 'x'.repeat(121) })).title).toBeDefined();
    expect(validateScheduleForm(form({ format: 'onsite', location: ' ' })).location).toBe(
      'An on-site interview needs a location.',
    );
    expect(validateScheduleForm(form({ format: 'onsite', location: 'Room 4' }))).toEqual({});
    expect(validateScheduleForm(form({ date: '' })).date).toBe('Choose a date.');
    expect(validateScheduleForm(form({ time: '9' })).time).toBe('Choose a start time.');
    expect(validateScheduleForm(form({ durationMinutes: 14 })).durationMinutes).toBeDefined();
    expect(validateScheduleForm(form({ durationMinutes: 481 })).durationMinutes).toBeDefined();
    expect(validateScheduleForm(form({ durationMinutes: 480 }))).toEqual({});
    expect(validateScheduleForm(form({ interviewerIds: [] })).interviewerIds).toBe('Choose at least one interviewer.');
    expect(validateScheduleForm(form({ interviewerIds: ['1', '2', '3', '4', '5', '6'] })).interviewerIds).toBe(
      'Choose at most 5 interviewers.',
    );
  });
});

describe('toScheduleRequest', () => {
  it('sends a local time without offset plus the zone', () => {
    expect(toScheduleRequest(form({ location: '  ', title: ' Panel ' }))).toEqual({
      title: 'Panel',
      format: 'video',
      location: null,
      startsAt: '2027-02-10T09:00',
      timeZone: 'Europe/Madrid',
      durationMinutes: 60,
      interviewerIds: ['u1'],
    });
  });
});

describe('time zones', () => {
  it('uses the browser zone when it is an IANA region', () => {
    expect(browserTimeZone(() => 'America/Bogota')).toBe('America/Bogota');
    expect(browserTimeZone(() => 'America/Argentina/Buenos_Aires')).toBe('America/Argentina/Buenos_Aires');
    expect(browserTimeZone(() => '+01:00')).toBe('UTC');
    expect(browserTimeZone(() => undefined)).toBe('UTC');
  });

  it('adds an unlisted own zone first, without duplicates', () => {
    expect(timeZoneOptions('Africa/Nairobi')[0]).toBe('Africa/Nairobi');
    const madrid = timeZoneOptions('Europe/Madrid');
    expect(madrid.filter((z) => z === 'Europe/Madrid')).toHaveLength(1);
  });
});

describe('conflicts', () => {
  it('reads only well-formed clashes from a scheduling_conflict body', () => {
    expect(readConflicts({ code: 'scheduling_conflict', message: 'x', conflicts: [clash, { reason: 'other' }] })).toEqual([
      clash,
    ]);
    expect(readConflicts({ code: 'stale_version', conflicts: [clash] })).toEqual([]);
    expect(readConflicts('<html>')).toEqual([]);
    expect(readConflicts(null)).toEqual([]);
  });

  it('describes each clash in the requested zone', () => {
    expect(describeConflict(clash)).toBe('Sam Rivera already has an interview on 10 Feb 2027, 09:00–10:00.');
    expect(describeConflict({ ...clash, reason: 'candidate_busy', person: null })).toBe(
      'The candidate already has an interview on 10 Feb 2027, 09:00–10:00.',
    );
    expect(describeConflict({ ...clash, person: { id: 'u1', displayName: null } })).toMatch(/^An interviewer/);
  });
});

describe('formatLocalRange', () => {
  it('formats from the strings, not the browser zone', () => {
    expect(formatLocalRange('2027-03-28T01:30:00', '2027-03-28T04:00:00')).toBe('28 Mar 2027, 01:30–04:00');
    expect(formatLocalRange('2027-01-31T23:30:00', '2027-02-01T00:30:00')).toBe(
      '31 Jan 2027, 23:30 – 1 Feb 2027, 00:30',
    );
    expect(formatLocalRange('bad', 'worse')).toBe('bad – worse');
  });
});

describe('serverFieldErrors', () => {
  it('keeps the first message per field', () => {
    expect(
      serverFieldErrors([
        { field: 'startsAt', message: 'must be in the future' },
        { field: 'startsAt', message: 'second' },
        { field: 'interviewerIds', message: 'must be members of this organization (not found: 1)' },
      ]),
    ).toEqual({
      startsAt: 'Must be in the future.',
      interviewerIds: 'Must be members of this organization (not found: 1).',
    });
  });
});
