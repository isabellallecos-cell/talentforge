import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';

import { toApiFailure } from '../../core/http/api-error';
import { FORMAT_LABELS, Interview, formatLocalRange } from '../../core/interviews/interviews.models';
import { OrganizationContext } from '../../core/organization/organization-context.service';
import {
  FeedbackErrors,
  FeedbackForm,
  NOTES_MAX,
  SUMMARY_MAX,
  Scorecard,
  ScorecardTemplate,
  describeMissing,
  formFromScorecard,
  hasUnsavedChanges,
  serverFeedbackErrors,
  toSaveRequest,
  validateFeedback,
} from '../../core/scorecards/scorecards.models';
import { ScorecardsApi } from '../../core/scorecards/scorecards.service';

/**
 * The signed-in interviewer's scorecard for one interview: a rating and
 * optional notes per criterion, a recommendation and a summary. Drafts can be
 * saved at any time; submitting saves pending changes first and is final.
 * Another tab's save is reported (409 `stale_version`) instead of being
 * overwritten.
 */
@Component({
  selector: 'tf-interview-feedback',
  imports: [FormsModule, RouterLink],
  template: `
    <div class="page-header">
      <h1>Interview feedback</h1>
      <a class="button secondary" routerLink="/interviews">My interviews</a>
    </div>

    @if (loadError(); as message) {
      <p class="error" role="alert">{{ message }}</p>
    } @else if (interview() && template() && card()) {
      <p class="lead">
        <strong>{{ interview()!.candidate.fullName ?? 'Candidate' }}</strong>
        @if (interview()!.jobTitle) { · {{ interview()!.jobTitle }} }
      </p>
      <p class="muted">
        {{ interview()!.title }} · {{ formatLabels[interview()!.format] }} ·
        {{ range(interview()!) }} ({{ interview()!.timeZone }})
      </p>

      @if (notice(); as message) {
        <p class="notice" role="status">{{ message }}</p>
      }
      @if (stale()) {
        <div class="error" role="alert">
          <p>This scorecard was saved from another tab or window. Reload it to see the latest version; your changes here are not saved.</p>
          <button type="button" class="secondary" (click)="reload()">Reload scorecard</button>
        </div>
      }
      @if (formError(); as message) {
        <p class="error" role="alert">{{ message }}</p>
      }

      @if (card()!.status === 'submitted') {
        <p class="status" data-status="approved">Submitted {{ submittedOn() }}</p>
        <dl class="submitted">
          @for (c of template()!.criteria; track c.key) {
            <div [attr.data-criterion]="c.key">
              <dt>{{ c.label }}</dt>
              <dd>
                {{ ratingLabel(form.ratings[c.key].rating) }}
                @if (form.ratings[c.key].notes) { <span class="notes">{{ form.ratings[c.key].notes }}</span> }
              </dd>
            </div>
          }
          <div>
            <dt>Recommendation</dt>
            <dd>{{ recommendationLabel(form.recommendation) }}</dd>
          </div>
          <div>
            <dt>Summary</dt>
            <dd class="notes">{{ form.summary }}</dd>
          </div>
        </dl>
        <p class="muted">Submitted feedback cannot be changed.</p>
      } @else if (interview()!.status === 'cancelled') {
        <p class="muted">This interview was cancelled, so it takes no feedback.</p>
      } @else {
        <p class="hint">
          Rate each criterion on what you saw in this interview. You can save a draft and come back;
          other interviewers' feedback stays hidden from you until you submit yours.
        </p>
        <form (ngSubmit)="save()" novalidate>
          @for (c of template()!.criteria; track c.key) {
            <fieldset class="criterion" [attr.data-criterion]="c.key"
              [attr.aria-invalid]="!!errors()['ratings.' + c.key]" [attr.aria-describedby]="'rating-error-' + c.key">
              <legend>{{ c.label }}</legend>
              <p class="hint">{{ c.description }}</p>
              <div class="scale" role="radiogroup" [attr.aria-label]="c.label">
                @for (option of template()!.ratingScale; track option.value) {
                  <label class="choice">
                    <input type="radio" [name]="'rating-' + c.key" [value]="+option.value"
                      [(ngModel)]="form.ratings[c.key].rating" [disabled]="busy()" />
                    <span>{{ option.value }} · {{ option.label }}</span>
                  </label>
                }
              </div>
              @if (errors()['ratings.' + c.key]; as e) {
                <p class="field-error" [id]="'rating-error-' + c.key">{{ e }}</p>
              }
              <label class="notes-label" [for]="'notes-' + c.key">Notes (optional)</label>
              <textarea [id]="'notes-' + c.key" [name]="'notes-' + c.key" rows="2" [attr.maxlength]="notesMax"
                [(ngModel)]="form.ratings[c.key].notes" [disabled]="busy()"
                [attr.aria-invalid]="!!errors()['ratings.' + c.key + '.notes']"
                [attr.aria-describedby]="'notes-error-' + c.key"></textarea>
              @if (errors()['ratings.' + c.key + '.notes']; as e) {
                <p class="field-error" [id]="'notes-error-' + c.key">{{ e }}</p>
              }
            </fieldset>
          }

          <fieldset class="criterion" [attr.aria-invalid]="!!errors()['recommendation']"
            aria-describedby="recommendation-error">
            <legend>Recommendation</legend>
            <div class="scale" role="radiogroup" aria-label="Recommendation">
              @for (option of template()!.recommendations; track option.value) {
                <label class="choice">
                  <input type="radio" name="recommendation" [value]="option.value"
                    [(ngModel)]="form.recommendation" [disabled]="busy()" />
                  <span>{{ option.label }}</span>
                </label>
              }
            </div>
            @if (errors()['recommendation']; as e) {
              <p class="field-error" id="recommendation-error">{{ e }}</p>
            }
          </fieldset>

          <div class="field">
            <label for="summary">Summary</label>
            <textarea id="summary" name="summary" rows="5" [attr.maxlength]="summaryMax" [(ngModel)]="form.summary"
              [disabled]="busy()" [attr.aria-invalid]="!!errors()['summary']"
              aria-describedby="summary-error summary-count"></textarea>
            <p class="hint" id="summary-count">{{ form.summary.trim().length }} / {{ summaryMax }} characters</p>
            @if (errors()['summary']; as e) {
              <p class="field-error" id="summary-error">{{ e }}</p>
            }
          </div>

          @if (card()!.status === 'draft' && card()!.missing.length > 0) {
            <p class="hint">Still needed before submitting: {{ missing() }}.</p>
          }

          @if (confirming()) {
            <div class="confirm" role="group" aria-labelledby="confirm-text">
              <p id="confirm-text">Submit this scorecard? Submitted feedback cannot be changed.</p>
              <div class="actions">
                <button type="button" (click)="submit()" [disabled]="busy()">Submit feedback</button>
                <button type="button" class="secondary" (click)="confirming.set(false)" [disabled]="busy()">Keep editing</button>
              </div>
            </div>
          } @else {
            <div class="actions">
              <button type="submit" class="secondary" [disabled]="busy() || stale()">Save draft</button>
              <button type="button" (click)="startSubmit()" [disabled]="busy() || stale()">Submit…</button>
            </div>
          }
        </form>
      }
    } @else {
      <p class="muted">Loading scorecard…</p>
    }
  `,
  styles: `
    .lead {
      margin-bottom: 0;
    }
    form {
      display: grid;
      gap: 1rem;
      max-width: 48rem;
    }
    .criterion {
      border: 1px solid var(--tf-border);
      border-radius: 4px;
      padding: 0.5rem 0.75rem 0.75rem;
      display: grid;
      gap: 0.375rem;
      min-width: 0;
    }
    legend {
      font-weight: 600;
    }
    .criterion .hint {
      margin: 0;
    }
    .scale {
      display: flex;
      flex-wrap: wrap;
      gap: 0.375rem 1rem;
    }
    .choice {
      display: flex;
      align-items: center;
      gap: 0.375rem;
      font-weight: normal;
    }
    .choice input {
      width: auto;
    }
    .notes-label {
      font-size: 0.875rem;
    }
    textarea {
      width: 100%;
      box-sizing: border-box;
    }
    .confirm {
      border: 1px solid var(--tf-border);
      border-radius: 4px;
      padding: 0.5rem 0.75rem;
      background: var(--tf-surface);
    }
    .submitted {
      display: grid;
      gap: 0.5rem;
      max-width: 48rem;
    }
    .submitted dt {
      font-weight: 600;
    }
    .submitted dd {
      margin: 0;
    }
    .notes {
      display: block;
      white-space: pre-wrap;
      overflow-wrap: anywhere;
      color: var(--tf-muted);
    }
  `,
})
export class InterviewFeedbackComponent {
  private readonly api = inject(ScorecardsApi);
  private readonly organizations = inject(OrganizationContext);

  /** `:interviewId` from the route. */
  readonly interviewId = input.required<string>();

  readonly formatLabels = FORMAT_LABELS;
  readonly summaryMax = SUMMARY_MAX;
  readonly notesMax = NOTES_MAX;

  readonly interview = signal<Interview | null>(null);
  readonly template = signal<ScorecardTemplate | null>(null);
  readonly card = signal<Scorecard | null>(null);
  readonly loadError = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly formError = signal<string | null>(null);
  readonly errors = signal<FeedbackErrors>({});
  readonly stale = signal(false);
  readonly confirming = signal(false);
  readonly busy = signal(false);
  form: FeedbackForm = { recommendation: '', summary: '', ratings: {} };
  private readonly reloads = signal(0);

  readonly missing = computed(() => {
    const card = this.card();
    const template = this.template();
    return card && template ? describeMissing(card.missing, template) : '';
  });
  readonly submittedOn = computed(() => {
    const at = this.card()?.submittedAt;
    return at ? `on ${at.slice(0, 10)} at ${at.slice(11, 16)} UTC` : '';
  });

  constructor() {
    effect((onCleanup) => {
      const organizationId = this.organizations.activeId();
      const interviewId = this.interviewId();
      this.reloads();
      if (!organizationId) {
        return;
      }
      this.loadError.set(null);
      const subscription = forkJoin({
        interview: this.api.interview(organizationId, interviewId),
        template: this.api.template(),
        card: this.api.mine(organizationId, interviewId),
      }).subscribe({
        next: ({ interview, template, card }) => {
          this.interview.set(interview);
          this.template.set(template);
          this.show(card);
        },
        error: (error: HttpErrorResponse) => this.loadError.set(toApiFailure(error).message),
      });
      onCleanup(() => subscription.unsubscribe());
    });
  }

  range(iv: Interview): string {
    return formatLocalRange(iv.localStart, iv.localEnd);
  }

  ratingLabel(rating: number | null): string {
    const option = this.template()?.ratingScale.find((o) => Number(o.value) === rating);
    return option ? `${option.value} · ${option.label}` : 'Not rated';
  }

  recommendationLabel(value: string): string {
    return this.template()?.recommendations.find((o) => o.value === value)?.label ?? value;
  }

  reload(): void {
    this.stale.set(false);
    this.notice.set(null);
    this.reloads.update((n) => n + 1);
  }

  save(): void {
    const template = this.template();
    if (!template || this.busy()) {
      return;
    }
    this.clearMessages();
    const errors = validateFeedback(this.form, template, false);
    this.errors.set(errors);
    if (Object.keys(errors).length > 0) {
      return;
    }
    if (!hasUnsavedChanges(this.form, template, this.card()) && this.card()?.version !== null) {
      this.notice.set('No changes to save.');
      return;
    }
    this.persist(() => this.notice.set('Draft saved.'));
  }

  startSubmit(): void {
    const template = this.template();
    if (!template || this.busy()) {
      return;
    }
    this.clearMessages();
    const errors = validateFeedback(this.form, template, true);
    this.errors.set(errors);
    if (Object.keys(errors).length === 0) {
      this.confirming.set(true);
    }
  }

  /** Saves pending changes first, then submits the stored draft. */
  submit(): void {
    const template = this.template();
    const card = this.card();
    if (!template || !card || this.busy()) {
      return;
    }
    this.confirming.set(false);
    if (hasUnsavedChanges(this.form, template, card) || card.version === null) {
      this.persist((saved) => this.sendSubmit(saved));
    } else {
      this.sendSubmit(card);
    }
  }

  private persist(then: (saved: Scorecard) => void): void {
    const organizationId = this.organizations.activeId();
    const card = this.card();
    if (!organizationId || !card) {
      return;
    }
    const request = toSaveRequest(this.form, card.version);
    this.busy.set(true);
    this.api.save(organizationId, this.interviewId(), request).subscribe({
      next: (saved) => {
        this.busy.set(false);
        this.card.set(saved);
        then(saved);
      },
      error: (error: HttpErrorResponse) => this.failed(error, request),
    });
  }

  private sendSubmit(card: Scorecard): void {
    const organizationId = this.organizations.activeId();
    if (!organizationId || card.version === null) {
      return;
    }
    this.busy.set(true);
    this.api.submit(organizationId, this.interviewId(), card.version).subscribe({
      next: (submitted) => {
        this.busy.set(false);
        this.show(submitted);
        this.notice.set('Feedback submitted. Thank you.');
      },
      error: (error: HttpErrorResponse) => this.failed(error, toSaveRequest(this.form, card.version)),
    });
  }

  private failed(error: HttpErrorResponse, sent: ReturnType<typeof toSaveRequest>): void {
    this.busy.set(false);
    const failure = toApiFailure(error);
    switch (failure.code) {
      case 'stale_version':
        this.stale.set(true);
        return;
      case 'scorecard_submitted':
        this.notice.set('This scorecard was already submitted, so the page was reloaded.');
        this.reloads.update((n) => n + 1);
        return;
      case 'interview_cancelled':
        this.notice.set('This interview was cancelled, so it takes no feedback.');
        this.reloads.update((n) => n + 1);
        return;
      case 'interview_not_started':
        this.formError.set('You can submit once the interview has started. Your draft is saved.');
        return;
    }
    if (failure.status === 422 && failure.fields.length > 0) {
      this.errors.set(serverFeedbackErrors(failure.fields, sent));
      this.formError.set('Some answers need attention.');
    } else {
      this.formError.set(failure.message);
    }
  }

  private show(card: Scorecard): void {
    const template = this.template();
    this.card.set(card);
    if (template) {
      this.form = formFromScorecard(template, card);
    }
    this.errors.set({});
    this.confirming.set(false);
  }

  private clearMessages(): void {
    this.notice.set(null);
    this.formError.set(null);
  }
}
