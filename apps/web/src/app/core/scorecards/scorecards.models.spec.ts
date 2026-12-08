import { describe, expect, it } from 'vitest';

import {
  FeedbackForm,
  Scorecard,
  ScorecardTemplate,
  describeMissing,
  formFromScorecard,
  hasUnsavedChanges,
  serverFeedbackErrors,
  toSaveRequest,
  validateFeedback,
} from './scorecards.models';

// Same lists as GET /v1/scorecard-template (docs/scorecards.md).
const TEMPLATE: ScorecardTemplate = {
  criteria: [
    { key: 'role_skills', label: 'Role skills', description: '' },
    { key: 'problem_solving', label: 'Problem solving', description: '' },
    { key: 'communication', label: 'Communication', description: '' },
    { key: 'collaboration', label: 'Collaboration', description: '' },
  ],
  ratingScale: [
    { value: '1', label: 'Does not meet' },
    { value: '2', label: 'Partly meets' },
    { value: '3', label: 'Meets' },
    { value: '4', label: 'Exceeds' },
  ],
  recommendations: [
    { value: 'strong_no', label: 'Strong no' },
    { value: 'no', label: 'No' },
    { value: 'yes', label: 'Yes' },
    { value: 'strong_yes', label: 'Strong yes' },
  ],
};

function card(overrides: Partial<Scorecard> = {}): Scorecard {
  return {
    id: 's1',
    interviewId: 'i1',
    applicationId: 'a1',
    author: { id: 'u1', displayName: 'Sam Rivera' },
    status: 'draft',
    recommendation: 'yes',
    summary: 'Clear thinker.',
    ratings: [{ criterion: 'communication', label: 'Communication', rating: 3, notes: 'Explained trade-offs.' }],
    missing: ['ratings.role_skills', 'ratings.problem_solving', 'ratings.collaboration'],
    submittedAt: null,
    updatedAt: '2026-12-08T10:00:00Z',
    version: 2,
    ...overrides,
  };
}

function complete(): FeedbackForm {
  const form = formFromScorecard(TEMPLATE, null);
  for (const key of Object.keys(form.ratings)) {
    form.ratings[key].rating = 3;
  }
  form.recommendation = 'yes';
  form.summary = 'Solid on every criterion.';
  return form;
}

describe('formFromScorecard', () => {
  it('has one empty entry per criterion when nothing is saved yet', () => {
    const form = formFromScorecard(TEMPLATE, null);
    expect(Object.keys(form.ratings)).toEqual(['role_skills', 'problem_solving', 'communication', 'collaboration']);
    expect(form.ratings['role_skills']).toEqual({ rating: null, notes: '' });
    expect(form.recommendation).toBe('');
    expect(form.summary).toBe('');
  });

  it('fills stored ratings, notes, recommendation and summary', () => {
    const form = formFromScorecard(TEMPLATE, card());
    expect(form.ratings['communication']).toEqual({ rating: 3, notes: 'Explained trade-offs.' });
    expect(form.ratings['collaboration'].rating).toBeNull();
    expect(form.recommendation).toBe('yes');
    expect(form.summary).toBe('Clear thinker.');
  });
});

describe('toSaveRequest', () => {
  it('leaves unrated criteria out, trims text and sends blanks as null', () => {
    const form = formFromScorecard(TEMPLATE, null);
    form.ratings['role_skills'] = { rating: 4, notes: '   ' };
    form.ratings['collaboration'] = { rating: 2, notes: '  Talked over others.  ' };
    form.summary = '  ';
    expect(toSaveRequest(form, null)).toEqual({
      version: null,
      recommendation: null,
      summary: null,
      ratings: [
        { criterion: 'collaboration', rating: 2, notes: 'Talked over others.' },
        { criterion: 'role_skills', rating: 4, notes: null },
      ],
    });
  });

  it('passes the loaded version through', () => {
    expect(toSaveRequest(complete(), 7).version).toBe(7);
  });
});

describe('validateFeedback', () => {
  it('accepts a partial draft', () => {
    expect(validateFeedback(formFromScorecard(TEMPLATE, null), TEMPLATE, false)).toEqual({});
  });

  it('asks for every rating, a recommendation and a summary before submitting', () => {
    const form = complete();
    form.ratings['problem_solving'].rating = null;
    form.recommendation = '';
    form.summary = '   ';
    expect(validateFeedback(form, TEMPLATE, true)).toEqual({
      'ratings.problem_solving': 'Rate problem solving.',
      recommendation: 'Choose a recommendation.',
      summary: 'Write a summary.',
    });
    expect(validateFeedback(complete(), TEMPLATE, true)).toEqual({});
  });

  it('enforces the server length limits on drafts too, counting trimmed text', () => {
    const form = formFromScorecard(TEMPLATE, null);
    form.summary = ` ${'a'.repeat(4000)} `;
    form.ratings['communication'].notes = 'b'.repeat(2000);
    expect(validateFeedback(form, TEMPLATE, false)).toEqual({});
    form.summary = 'a'.repeat(4001);
    form.ratings['communication'].notes = 'b'.repeat(2001);
    expect(validateFeedback(form, TEMPLATE, false)).toEqual({
      'ratings.communication.notes': 'Use at most 2000 characters.',
      summary: 'Use at most 4000 characters.',
    });
  });
});

describe('hasUnsavedChanges', () => {
  it('ignores whitespace that would not be stored', () => {
    const form = formFromScorecard(TEMPLATE, card());
    expect(hasUnsavedChanges(form, TEMPLATE, card())).toBe(false);
    form.summary = '  Clear thinker.  ';
    expect(hasUnsavedChanges(form, TEMPLATE, card())).toBe(false);
  });

  it('notices a new rating, a changed note or a different recommendation', () => {
    const rated = formFromScorecard(TEMPLATE, card());
    rated.ratings['role_skills'].rating = 2;
    expect(hasUnsavedChanges(rated, TEMPLATE, card())).toBe(true);
    const noted = formFromScorecard(TEMPLATE, card());
    noted.ratings['communication'].notes = 'Changed.';
    expect(hasUnsavedChanges(noted, TEMPLATE, card())).toBe(true);
    const recommended = formFromScorecard(TEMPLATE, card());
    recommended.recommendation = 'strong_yes';
    expect(hasUnsavedChanges(recommended, TEMPLATE, card())).toBe(true);
  });

  it('treats an empty form as unchanged when nothing was saved yet', () => {
    expect(hasUnsavedChanges(formFromScorecard(TEMPLATE, null), TEMPLATE, null)).toBe(false);
  });
});

describe('describeMissing', () => {
  it('names criteria by label and joins the list in words', () => {
    expect(describeMissing(['ratings.role_skills', 'recommendation', 'summary'], TEMPLATE)).toBe(
      'role skills, recommendation and summary',
    );
    expect(describeMissing(['summary'], TEMPLATE)).toBe('summary');
    expect(describeMissing([], TEMPLATE)).toBe('');
  });
});

describe('serverFeedbackErrors', () => {
  it('maps indexed rating fields back to the criterion that was sent at that index', () => {
    const sent = toSaveRequest(complete(), 1);
    // Sorted by criterion: collaboration, communication, problem_solving, role_skills.
    expect(
      serverFeedbackErrors(
        [
          { field: 'ratings[1].notes', message: 'must be at most 2000 characters' },
          { field: 'ratings[3].rating', message: 'must be from 1 to 4' },
          { field: 'summary', message: 'must be at most 4000 characters' },
        ],
        sent,
      ),
    ).toEqual({
      'ratings.communication.notes': 'Must be at most 2000 characters.',
      'ratings.role_skills': 'Must be from 1 to 4.',
      summary: 'Must be at most 4000 characters.',
    });
  });

  it('keeps submit-time field names and rewords "required before submitting"', () => {
    expect(
      serverFeedbackErrors([{ field: 'ratings.collaboration', message: 'is required before submitting' }], toSaveRequest(complete(), 1)),
    ).toEqual({ 'ratings.collaboration': 'Required before submitting.' });
  });

  it('puts an index that was not sent on the ratings list as a whole', () => {
    expect(
      serverFeedbackErrors([{ field: 'ratings[9].criterion', message: 'is required' }], toSaveRequest(complete(), 1)),
    ).toEqual({ ratings: 'Is required.' });
  });
});
