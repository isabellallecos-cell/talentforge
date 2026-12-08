/** `GET /v1/scorecard-template`: the same criteria, scale and recommendations for every candidate. */
export interface ScorecardTemplate {
  criteria: { key: string; label: string; description: string }[];
  ratingScale: { value: string; label: string }[];
  recommendations: { value: string; label: string }[];
}

export type ScorecardStatus = 'not_started' | 'draft' | 'submitted';

/** `ScorecardResponse`; `id` and `version` are null until the first save. */
export interface Scorecard {
  id: string | null;
  interviewId: string;
  applicationId: string;
  author: { id: string; displayName: string | null };
  status: ScorecardStatus;
  recommendation: string | null;
  summary: string | null;
  ratings: { criterion: string; label: string; rating: number; notes: string | null }[];
  missing: string[];
  submittedAt: string | null;
  updatedAt: string | null;
  version: number | null;
}

export interface SaveScorecardRequest {
  version: number | null;
  recommendation: string | null;
  summary: string | null;
  ratings: { criterion: string; rating: number; notes: string | null }[];
}

/** What the form edits: one entry per template criterion. */
export interface FeedbackForm {
  recommendation: string;
  summary: string;
  ratings: Record<string, { rating: number | null; notes: string }>;
}

/** Keys match the server's field names: `ratings.<key>`, `ratings.<key>.notes`, `recommendation`, `summary`. */
export type FeedbackErrors = Record<string, string>;

export const SUMMARY_MAX = 4000;
export const NOTES_MAX = 2000;

export function formFromScorecard(template: ScorecardTemplate, card: Scorecard | null): FeedbackForm {
  const ratings: FeedbackForm['ratings'] = {};
  for (const criterion of template.criteria) {
    const stored = card?.ratings.find((r) => r.criterion === criterion.key);
    ratings[criterion.key] = { rating: stored?.rating ?? null, notes: stored?.notes ?? '' };
  }
  return { recommendation: card?.recommendation ?? '', summary: card?.summary ?? '', ratings };
}

/** Blank text becomes null and unrated criteria are left out, as the server stores them. */
export function toSaveRequest(form: FeedbackForm, version: number | null): SaveScorecardRequest {
  const ratings = Object.entries(form.ratings)
    .filter(([, r]) => r.rating !== null)
    .map(([criterion, r]) => ({ criterion, rating: r.rating as number, notes: blankToNull(r.notes) }))
    .sort((a, b) => a.criterion.localeCompare(b.criterion));
  return {
    version,
    recommendation: form.recommendation === '' ? null : form.recommendation,
    summary: blankToNull(form.summary),
    ratings,
  };
}

/**
 * Length limits apply to drafts too. With `forSubmit`, also every rule the
 * server checks before accepting a submission: all criteria rated, a
 * recommendation and a summary.
 */
export function validateFeedback(form: FeedbackForm, template: ScorecardTemplate, forSubmit: boolean): FeedbackErrors {
  const errors: FeedbackErrors = {};
  for (const criterion of template.criteria) {
    const entry = form.ratings[criterion.key];
    if (forSubmit && (entry?.rating ?? null) === null) {
      errors[`ratings.${criterion.key}`] = `Rate ${criterion.label.toLowerCase()}.`;
    }
    if (entry && entry.notes.trim().length > NOTES_MAX) {
      errors[`ratings.${criterion.key}.notes`] = `Use at most ${NOTES_MAX} characters.`;
    }
  }
  if (forSubmit && form.recommendation === '') {
    errors['recommendation'] = 'Choose a recommendation.';
  }
  const summary = form.summary.trim();
  if (summary.length > SUMMARY_MAX) {
    errors['summary'] = `Use at most ${SUMMARY_MAX} characters.`;
  } else if (forSubmit && summary === '') {
    errors['summary'] = 'Write a summary.';
  }
  return errors;
}

/** True when the form differs from what the server last returned. */
export function hasUnsavedChanges(form: FeedbackForm, template: ScorecardTemplate, card: Scorecard | null): boolean {
  const saved = toSaveRequest(formFromScorecard(template, card), null);
  const current = toSaveRequest(form, null);
  return JSON.stringify(saved) !== JSON.stringify(current);
}

/** "Role skills, recommendation and summary" from the server's `missing` list. */
export function describeMissing(missing: string[], template: ScorecardTemplate): string {
  const names = missing.map((key) => {
    if (key.startsWith('ratings.')) {
      const criterion = template.criteria.find((c) => `ratings.${c.key}` === key);
      return criterion ? criterion.label.toLowerCase() : key;
    }
    return key;
  });
  if (names.length <= 1) {
    return names.join('');
  }
  return `${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}`;
}

/** Maps 422 field errors (`ratings[0].notes`, `ratings.role_skills`, `summary`) onto the form. */
export function serverFeedbackErrors(
  fields: { field: string; message: string }[],
  sent: SaveScorecardRequest,
): FeedbackErrors {
  const errors: FeedbackErrors = {};
  for (const { field, message } of fields) {
    const indexed = /^ratings\[(\d+)\](?:\.(\w+))?$/.exec(field);
    let key = field;
    if (indexed) {
      const criterion = sent.ratings[Number(indexed[1])]?.criterion;
      key = criterion ? `ratings.${criterion}${indexed[2] === 'notes' ? '.notes' : ''}` : 'ratings';
    }
    errors[key] ??= message === 'is required before submitting' ? 'Required before submitting.' : sentence(message);
  }
  return errors;
}

function blankToNull(value: string): string | null {
  const trimmed = value.trim();
  return trimmed === '' ? null : trimmed;
}

function sentence(message: string): string {
  const text = message.charAt(0).toUpperCase() + message.slice(1);
  return text.endsWith('.') ? text : `${text}.`;
}
