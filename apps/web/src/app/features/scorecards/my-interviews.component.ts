import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { toApiFailure } from '../../core/http/api-error';
import { FORMAT_LABELS, Interview, formatLocalRange } from '../../core/interviews/interviews.models';
import { OrganizationContext } from '../../core/organization/organization-context.service';
import { ScorecardsApi } from '../../core/scorecards/scorecards.service';

/** How far back finished interviews stay listed so feedback can still be written. */
export const RECENT_DAYS = 14;

/**
 * Interviews the signed-in member sits on: upcoming ones and those that ended
 * in the last {@link RECENT_DAYS} days, each linking to the member's own
 * scorecard when they may write one.
 */
@Component({
  selector: 'tf-my-interviews',
  imports: [RouterLink],
  template: `
    <div class="page-header">
      <h1>My interviews</h1>
    </div>
    <p class="muted">Upcoming interviews and those that ended in the last {{ recentDays }} days.</p>

    @if (error(); as message) {
      <p class="error" role="alert">{{ message }}</p>
    } @else if (interviews(); as list) {
      @if (list.length === 0) {
        <p class="muted">You have no interviews in this period.</p>
      } @else {
        <ul class="interviews">
          @for (iv of list; track iv.id) {
            <li [attr.data-interview]="iv.id">
              <strong>{{ iv.candidate.fullName ?? 'Candidate' }}</strong>
              <span>{{ iv.title }}{{ iv.jobTitle ? ' · ' + iv.jobTitle : '' }}</span>
              <span class="sub">{{ range(iv) }} ({{ iv.timeZone }}) · {{ formatLabels[iv.format] }}</span>
              @if (canWriteFeedback()) {
                <a [routerLink]="['/interviews', iv.id, 'feedback']"
                  [attr.aria-label]="'Feedback for ' + (iv.candidate.fullName ?? 'candidate') + ', ' + iv.title">Feedback</a>
              }
            </li>
          }
        </ul>
      }
    } @else {
      <p class="muted">Loading interviews…</p>
    }
  `,
  styles: `
    .interviews {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      gap: 0.5rem;
    }
    .interviews li {
      background: var(--tf-surface);
      border: 1px solid var(--tf-border);
      border-radius: 4px;
      padding: 0.5rem 0.75rem;
      display: grid;
      gap: 0.125rem;
    }
    .sub {
      font-size: 0.8125rem;
      color: var(--tf-muted);
    }
  `,
})
export class MyInterviewsComponent {
  private readonly api = inject(ScorecardsApi);
  private readonly organizations = inject(OrganizationContext);

  readonly recentDays = RECENT_DAYS;
  readonly formatLabels = FORMAT_LABELS;
  readonly interviews = signal<Interview[] | null>(null);
  readonly error = signal<string | null>(null);
  readonly canWriteFeedback = computed(() => this.organizations.permissions().has('scorecards:submit'));

  constructor() {
    effect((onCleanup) => {
      const organizationId = this.organizations.activeId();
      if (!organizationId) {
        return;
      }
      this.error.set(null);
      const subscription = this.api.myInterviews(organizationId, RECENT_DAYS).subscribe({
        next: (list) => this.interviews.set(list),
        error: (error: HttpErrorResponse) => this.error.set(toApiFailure(error).message),
      });
      onCleanup(() => subscription.unsubscribe());
    });
  }

  range(iv: Interview): string {
    return formatLocalRange(iv.localStart, iv.localEnd);
  }
}
