import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';

import { ROLE_LABELS } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { toApiFailure } from '../../core/http/api-error';
import {
  DURATIONS,
  FORMATS,
  FORMAT_LABELS,
  Interview,
  SCHEDULABLE_STAGES,
  ScheduleErrors,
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
} from '../../core/interviews/interviews.models';
import { ApplicationSummary, InterviewsApi, MemberOption } from '../../core/interviews/interviews.service';
import { OrganizationContext } from '../../core/organization/organization-context.service';
import { STAGE_LABELS } from '../../core/pipeline/pipeline.models';

/**
 * One application's interviews. Staff with `candidates:view` see the list;
 * recruiters and admins (`candidates:manage`) also schedule and cancel. Times
 * are entered and shown on the wall clock of the chosen IANA zone; the server
 * refuses clashes with an interviewer's or the candidate's other interviews
 * and the page lists them.
 */
@Component({
  selector: 'tf-application-interviews',
  imports: [FormsModule, RouterLink],
  template: `
    <div class="page-header">
      <h1>Interviews{{ application() ? ' · ' + application()!.applicant.fullName : '' }}</h1>
      @if (application(); as app) {
        <a class="button secondary" routerLink="/pipeline" [queryParams]="{ posting: app.jobPostingId }">Back to pipeline</a>
      }
    </div>

    @if (loadError(); as message) {
      <p class="error" role="alert">{{ message }}</p>
    } @else if (application(); as app) {
      <p class="muted">Stage: {{ stageLabels[app.stage] }}</p>
      @if (notice(); as message) {
        <p class="notice" role="status">{{ message }}</p>
      }

      <section aria-labelledby="list-heading">
        <h2 id="list-heading">Scheduled and past interviews</h2>
        @if (interviews(); as list) {
          @if (list.length === 0) {
            <p class="muted">No interviews yet.</p>
          } @else {
            <ul class="interviews">
              @for (iv of list; track iv.id) {
                <li [attr.data-interview]="iv.id" [class.cancelled]="iv.status === 'cancelled'">
                  <strong>{{ iv.title }}</strong>
                  <span class="when">{{ range(iv) }} <span class="zone">({{ iv.timeZone }})</span></span>
                  <span class="sub">
                    {{ formatLabels[iv.format] }}{{ iv.location ? ' · ' + iv.location : '' }} ·
                    {{ iv.durationMinutes }} min · with {{ names(iv) }}
                  </span>
                  @if (canWriteFeedback(iv)) {
                    <a class="feedback-link" [routerLink]="['/interviews', iv.id, 'feedback']"
                      [attr.aria-label]="'Your feedback for ' + iv.title + ' on ' + range(iv)">Your feedback</a>
                  }
                  @if (iv.status === 'cancelled') {
                    <span class="sub">Cancelled by {{ iv.cancellation?.by?.displayName }}: {{ iv.cancellation?.reason }}</span>
                  } @else if (canManage()) {
                    @if (cancelling() === iv.id) {
                      <form class="cancel-form" (ngSubmit)="confirmCancel(iv)">
                        <label [for]="'cancel-' + iv.id">Reason for cancelling</label>
                        <textarea [id]="'cancel-' + iv.id" name="cancelReason" rows="2" maxlength="2000"
                          [(ngModel)]="cancelReason" [attr.aria-invalid]="!!cancelError()"
                          [attr.aria-describedby]="'cancel-error-' + iv.id"></textarea>
                        @if (cancelError(); as err) {
                          <span class="field-error" [id]="'cancel-error-' + iv.id">{{ err }}</span>
                        }
                        <div class="actions">
                          <button type="submit" class="danger" [disabled]="busy()">Cancel interview</button>
                          <button type="button" class="secondary" (click)="cancelling.set(null)" [disabled]="busy()">Keep it</button>
                        </div>
                      </form>
                    } @else {
                      <div class="actions">
                        <button type="button" class="secondary small" [disabled]="busy()"
                          [attr.aria-label]="'Cancel ' + iv.title + ' on ' + range(iv)" (click)="startCancel(iv)">Cancel…</button>
                      </div>
                    }
                  }
                </li>
              }
            </ul>
          }
        } @else {
          <p class="muted">Loading interviews…</p>
        }
      </section>

      @if (canManage()) {
        <section aria-labelledby="schedule-heading">
          <h2 id="schedule-heading">Schedule an interview</h2>
          @if (!schedulable()) {
            <p class="muted">Interviews can be scheduled while the application is in screening, interview or offer.</p>
          } @else {
            @if (conflicts().length > 0) {
              <div class="error" role="alert">
                <p>This time clashes with other interviews. Choose another time or other interviewers.</p>
                <ul class="conflicts">
                  @for (c of conflicts(); track c.interviewId + (c.person?.id ?? 'candidate')) {
                    <li>{{ describe(c) }}</li>
                  }
                </ul>
                <p class="hint">Times are shown in {{ form.timeZone }}.</p>
              </div>
            }
            @if (formError(); as message) {
              <p class="error" role="alert">{{ message }}</p>
            }
            <form class="form-grid" (ngSubmit)="schedule()" novalidate>
              <div class="field wide">
                <label for="iv-title">Title</label>
                <input id="iv-title" name="title" [(ngModel)]="form.title" maxlength="120"
                  [attr.aria-invalid]="!!errors().title" aria-describedby="iv-title-error" />
                @if (errors().title; as e) { <p id="iv-title-error" class="field-error">{{ e }}</p> }
              </div>
              <div class="field">
                <label for="iv-format">Format</label>
                <select id="iv-format" name="format" [(ngModel)]="form.format">
                  @for (f of formats; track f) {
                    <option [value]="f">{{ formatLabels[f] }}</option>
                  }
                </select>
              </div>
              <div class="field">
                <label for="iv-location">Location or meeting link{{ form.format === 'onsite' ? '' : ' (optional)' }}</label>
                <input id="iv-location" name="location" [(ngModel)]="form.location" maxlength="300"
                  [attr.aria-invalid]="!!errors().location" aria-describedby="iv-location-error" />
                @if (errors().location; as e) { <p id="iv-location-error" class="field-error">{{ e }}</p> }
              </div>
              <div class="field">
                <label for="iv-date">Date</label>
                <input id="iv-date" name="date" type="date" [(ngModel)]="form.date"
                  [attr.aria-invalid]="!!(errors().date || errors().startsAt)" aria-describedby="iv-date-error iv-start-error" />
                @if (errors().date; as e) { <p id="iv-date-error" class="field-error">{{ e }}</p> }
              </div>
              <div class="field">
                <label for="iv-time">Start time</label>
                <input id="iv-time" name="time" type="time" step="60" [(ngModel)]="form.time"
                  [attr.aria-invalid]="!!(errors().time || errors().startsAt)" aria-describedby="iv-time-error iv-start-error" />
                @if (errors().time; as e) { <p id="iv-time-error" class="field-error">{{ e }}</p> }
              </div>
              <div class="field">
                <label for="iv-zone">Time zone</label>
                <select id="iv-zone" name="timeZone" [(ngModel)]="form.timeZone"
                  [attr.aria-invalid]="!!errors().timeZone" aria-describedby="iv-zone-error">
                  @for (z of zones; track z) {
                    <option [value]="z">{{ z }}</option>
                  }
                </select>
                @if (errors().timeZone; as e) { <p id="iv-zone-error" class="field-error">{{ e }}</p> }
              </div>
              <div class="field">
                <label for="iv-duration">Duration</label>
                <select id="iv-duration" name="durationMinutes" [(ngModel)]="form.durationMinutes"
                  [attr.aria-invalid]="!!errors().durationMinutes" aria-describedby="iv-duration-error">
                  @for (d of durations; track d) {
                    <option [ngValue]="d">{{ durationLabel(d) }}</option>
                  }
                </select>
                @if (errors().durationMinutes; as e) { <p id="iv-duration-error" class="field-error">{{ e }}</p> }
              </div>
              @if (errors().startsAt; as e) {
                <p id="iv-start-error" class="field-error wide">{{ e }}</p>
              }
              <fieldset class="field wide" [attr.aria-invalid]="!!errors().interviewerIds"
                aria-describedby="iv-interviewers-error">
                <legend>Interviewers (1–5)</legend>
                @if (members(); as people) {
                  <div class="people">
                    @for (m of people; track m.userId) {
                      <label class="check">
                        <input type="checkbox" [checked]="form.interviewerIds.includes(m.userId)"
                          (change)="toggle(m.userId, $event)" [attr.data-user]="m.userId" />
                        {{ m.displayName }} <span class="muted">({{ roleLabels[m.role] }})</span>
                      </label>
                    }
                  </div>
                } @else if (membersError(); as message) {
                  <p class="error">{{ message }}</p>
                } @else {
                  <p class="muted">Loading members…</p>
                }
                @if (errors().interviewerIds; as e) { <p id="iv-interviewers-error" class="field-error">{{ e }}</p> }
              </fieldset>
              <div class="actions wide">
                <button type="submit" [disabled]="busy()">Schedule interview</button>
              </div>
            </form>
          }
        </section>
      }
    } @else {
      <p class="muted">Loading application…</p>
    }
  `,
  styles: `
    section {
      margin-top: 1.5rem;
    }
    h2 {
      font-size: 1.125rem;
    }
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
    .interviews li.cancelled strong,
    .interviews li.cancelled .when {
      text-decoration: line-through;
      color: var(--tf-muted);
    }
    .sub,
    .zone {
      font-size: 0.8125rem;
      color: var(--tf-muted);
    }
    .conflicts {
      margin: 0.25rem 0;
      padding-left: 1.25rem;
    }
    .cancel-form {
      display: grid;
      gap: 0.25rem;
      margin-top: 0.25rem;
    }
    fieldset {
      border: 1px solid var(--tf-border);
      border-radius: 4px;
      padding: 0.5rem 0.75rem;
    }
    .people {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(14rem, 1fr));
      gap: 0.25rem 1rem;
    }
    .check {
      display: flex;
      align-items: center;
      gap: 0.5rem;
      font-weight: normal;
    }
    .check input {
      width: auto;
    }
    .feedback-link {
      justify-self: start;
      font-size: 0.875rem;
    }
    button.small {
      padding: 0.2rem 0.5rem;
      font-size: 0.8125rem;
    }
  `,
})
export class ApplicationInterviewsComponent {
  private readonly api = inject(InterviewsApi);
  private readonly organizations = inject(OrganizationContext);
  private readonly auth = inject(AuthService);

  /** `:applicationId` from the route. */
  readonly applicationId = input.required<string>();

  readonly stageLabels = STAGE_LABELS;
  readonly formatLabels = FORMAT_LABELS;
  readonly roleLabels = ROLE_LABELS;
  readonly formats = FORMATS;
  readonly durations = DURATIONS;
  readonly zones = timeZoneOptions(browserTimeZone());

  readonly application = signal<ApplicationSummary | null>(null);
  readonly interviews = signal<Interview[] | null>(null);
  readonly members = signal<MemberOption[] | null>(null);
  readonly membersError = signal<string | null>(null);
  readonly loadError = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly formError = signal<string | null>(null);
  readonly errors = signal<ScheduleErrors>({});
  readonly conflicts = signal<SchedulingConflict[]>([]);
  readonly cancelling = signal<string | null>(null);
  readonly cancelError = signal<string | null>(null);
  readonly busy = signal(false);
  form: ScheduleForm = emptyForm(browserTimeZone());
  cancelReason = '';
  private readonly reloads = signal(0);

  readonly canManage = computed(() => this.organizations.permissions().has('candidates:manage'));
  readonly schedulable = computed(() => {
    const app = this.application();
    return !!app && SCHEDULABLE_STAGES.includes(app.stage);
  });

  constructor() {
    effect((onCleanup) => {
      const organizationId = this.organizations.activeId();
      const applicationId = this.applicationId();
      this.reloads();
      if (!organizationId) {
        return;
      }
      this.loadError.set(null);
      const app = this.api.application(organizationId, applicationId).subscribe({
        next: (a) => this.application.set(a),
        error: (error: HttpErrorResponse) => this.loadError.set(toApiFailure(error).message),
      });
      const list = this.api.list(organizationId, applicationId).subscribe({
        next: (items) => this.interviews.set(items),
        error: (error: HttpErrorResponse) => this.loadError.set(toApiFailure(error).message),
      });
      onCleanup(() => {
        app.unsubscribe();
        list.unsubscribe();
      });
    });

    effect((onCleanup) => {
      const organizationId = this.organizations.activeId();
      if (!organizationId || !this.canManage()) {
        return;
      }
      const subscription = this.api.members(organizationId).subscribe({
        next: (people) =>
          this.members.set([...people].sort((a, b) => a.displayName.localeCompare(b.displayName))),
        error: (error: HttpErrorResponse) => this.membersError.set(toApiFailure(error).message),
      });
      onCleanup(() => subscription.unsubscribe());
    });
  }

  range(iv: Interview): string {
    return formatLocalRange(iv.localStart, iv.localEnd);
  }

  /** Panel members with `scorecards:submit` write their own scorecard from here. */
  canWriteFeedback(iv: Interview): boolean {
    const userId = this.auth.user()?.id;
    return (
      iv.status === 'scheduled' &&
      !!userId &&
      this.organizations.permissions().has('scorecards:submit') &&
      iv.interviewers.some((p) => p.id === userId)
    );
  }

  names(iv: Interview): string {
    return iv.interviewers.map((p) => p.displayName ?? 'someone').join(', ');
  }

  durationLabel(minutes: number): string {
    if (minutes < 60) {
      return `${minutes} min`;
    }
    const hours = minutes / 60;
    return `${hours} ${hours === 1 ? 'hour' : 'hours'}`;
  }

  describe(conflict: SchedulingConflict): string {
    return describeConflict(conflict);
  }

  toggle(userId: string, event: Event): void {
    const checked = (event.target as HTMLInputElement).checked;
    const ids = this.form.interviewerIds.filter((id) => id !== userId);
    this.form.interviewerIds = checked ? [...ids, userId] : ids;
  }

  schedule(): void {
    const organizationId = this.organizations.activeId();
    if (!organizationId || this.busy()) {
      return;
    }
    this.notice.set(null);
    this.formError.set(null);
    this.conflicts.set([]);
    const errors = validateScheduleForm(this.form);
    this.errors.set(errors);
    if (Object.keys(errors).length > 0) {
      return;
    }
    this.busy.set(true);
    const request = toScheduleRequest(this.form);
    this.api.schedule(organizationId, this.applicationId(), request).subscribe({
      next: (created) => {
        this.busy.set(false);
        this.notice.set(`Interview scheduled for ${this.range(created)} (${created.timeZone}).`);
        this.form = { ...emptyForm(this.form.timeZone), durationMinutes: this.form.durationMinutes };
        this.reload();
      },
      error: (error: HttpErrorResponse) => {
        this.busy.set(false);
        const failure = toApiFailure(error);
        if (failure.code === 'scheduling_conflict') {
          this.conflicts.set(readConflicts(error.error));
        } else if (failure.status === 422 && failure.fields.length > 0) {
          this.errors.set(serverFieldErrors(failure.fields));
        } else if (failure.code === 'application_not_schedulable') {
          this.notice.set(failure.message);
          this.reload();
        } else {
          this.formError.set(failure.message);
        }
      },
    });
  }

  startCancel(iv: Interview): void {
    this.notice.set(null);
    this.cancelReason = '';
    this.cancelError.set(null);
    this.cancelling.set(iv.id);
  }

  confirmCancel(iv: Interview): void {
    const organizationId = this.organizations.activeId();
    const reason = this.cancelReason.trim();
    if (!organizationId || this.busy()) {
      return;
    }
    if (reason === '') {
      this.cancelError.set('Enter a reason.');
      return;
    }
    this.busy.set(true);
    this.api.cancel(organizationId, iv.id, iv.version, reason).subscribe({
      next: () => {
        this.busy.set(false);
        this.cancelling.set(null);
        this.notice.set(`${iv.title} on ${this.range(iv)} was cancelled.`);
        this.reload();
      },
      error: (error: HttpErrorResponse) => {
        this.busy.set(false);
        const failure = toApiFailure(error);
        if (failure.code === 'stale_version' || failure.code === 'interview_not_scheduled') {
          this.cancelling.set(null);
          this.notice.set('This interview was changed by someone else, so the list was reloaded.');
          this.reload();
        } else if (failure.status === 422 && failure.fields.length > 0) {
          this.cancelError.set(failure.fields.find((f) => f.field === 'reason')?.message ?? failure.message);
        } else {
          this.cancelError.set(failure.message);
        }
      },
    });
  }

  private reload(): void {
    this.reloads.update((n) => n + 1);
  }
}
