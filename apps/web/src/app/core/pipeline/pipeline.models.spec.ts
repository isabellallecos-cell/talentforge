import { describe, expect, it } from 'vitest';

import {
  PipelineBoard,
  PipelineCard,
  STAGES,
  moveOptions,
  parseStageFilter,
  requiresReason,
  timeInStage,
  toColumns,
} from './pipeline.models';

function card(id: string, stage: PipelineCard['stage'], allowedStages: PipelineCard['allowedStages'] = []): PipelineCard {
  return {
    id,
    applicant: { id: `p-${id}`, fullName: `Person ${id}` },
    stage,
    stageChangedAt: '2026-03-01T08:00:00Z',
    submittedAt: '2026-03-01T08:00:00Z',
    version: 0,
    allowedStages,
  };
}

const BOARD: PipelineBoard = {
  posting: { id: 'p1', title: 'Platform Engineer', status: 'open' },
  counts: { submitted: 2, screening: 1, interview: 0, offer: 0, hired: 0, rejected: 1, withdrawn: 0 },
  applications: [card('a', 'submitted'), card('b', 'screening'), card('c', 'submitted'), card('d', 'rejected')],
  truncated: false,
};

describe('toColumns', () => {
  it('makes one column per stage in pipeline order, keeping server order within a column', () => {
    const columns = toColumns(BOARD, null);
    expect(columns.map((c) => c.stage)).toEqual([...STAGES]);
    expect(columns[0].cards.map((c) => c.id)).toEqual(['a', 'c']);
    expect(columns[2]).toMatchObject({ label: 'Interview', count: 0, cards: [] });
  });

  it('shows only the filtered stage, with its posting-wide count', () => {
    const columns = toColumns(BOARD, 'rejected');
    expect(columns).toHaveLength(1);
    expect(columns[0]).toMatchObject({ stage: 'rejected', count: 1 });
    expect(columns[0].cards.map((c) => c.id)).toEqual(['d']);
  });
});

describe('parseStageFilter', () => {
  it('accepts known stages only', () => {
    expect(parseStageFilter('offer')).toBe('offer');
    expect(parseStageFilter('Offer')).toBeNull();
    expect(parseStageFilter('')).toBeNull();
    expect(parseStageFilter(undefined)).toBeNull();
  });
});

describe('requiresReason', () => {
  it('matches the server rule: only one step forward is free', () => {
    expect(requiresReason('submitted', 'screening')).toBe(false);
    expect(requiresReason('offer', 'hired')).toBe(false);
    expect(requiresReason('interview', 'screening')).toBe(true);
    expect(requiresReason('screening', 'rejected')).toBe(true);
    expect(requiresReason('offer', 'withdrawn')).toBe(true);
    expect(requiresReason('rejected', 'screening')).toBe(true);
  });
});

describe('moveOptions', () => {
  it('orders forward, back, reject, withdraw and flags reasons', () => {
    const options = moveOptions(card('x', 'interview', ['withdrawn', 'screening', 'rejected', 'offer']));
    expect(options.map((o) => o.stage)).toEqual(['offer', 'screening', 'rejected', 'withdrawn']);
    expect(options.map((o) => o.label)).toEqual(['Move to offer', 'Back to screening', 'Reject', 'Mark withdrawn']);
    expect(options.map((o) => o.reasonRequired)).toEqual([false, true, true, true]);
  });

  it('labels reconsidering a rejection and drops unknown stages', () => {
    const options = moveOptions(card('x', 'rejected', ['screening', 'archived' as never]));
    expect(options).toEqual([{ stage: 'screening', label: 'Reconsider (back to screening)', reasonRequired: true }]);
  });

  it('offers nothing to callers who cannot move applications', () => {
    expect(moveOptions(card('x', 'submitted'))).toEqual([]);
  });
});

describe('timeInStage', () => {
  const now = new Date('2026-03-10T12:00:00Z');
  it('counts whole days', () => {
    expect(timeInStage('2026-03-10T01:00:00Z', now)).toBe('today');
    expect(timeInStage('2026-03-09T11:00:00Z', now)).toBe('1 day');
    expect(timeInStage('2026-02-28T12:00:00Z', now)).toBe('10 days');
    expect(timeInStage('not a date', now)).toBe('');
  });
});
