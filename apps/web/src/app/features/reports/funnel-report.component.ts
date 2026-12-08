import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';

import { JobPosting } from '../../core/careers/careers.models';
import { JobPostingsApi } from '../../core/careers/careers.service';
import { toApiFailure } from '../../core/http/api-error';
import { OrganizationContext } from '../../core/organization/organization-context.service';
import {
  DateRange,
  FunnelReport,
  RANGE_PRESETS,
  SMALL_COHORT,
  matchingPreset,
  presetRange,
  rangeDays,
  rangeFromQuery,
  rangeProblem,
  summarizeExits,
  toCurrentStages,
  toFunnelRows,
} from '../../core/reports/funnel.models';
import { ReportsApi } from '../../core/reports/reports.service';

/**
 * Recruiting metrics: the funnel for applications submitted in a period,
 * optionally for one posting. Range and posting live in the URL so a view can
 * be shared; every number comes from the API, the page only formats it.
 */
@Component({
  selector: 'tf-funnel-report',
  imports: [DatePipe, FormsModule],
  template: `
    <div class="page-header">
      <h1>Recruiting metrics</h1>
    </div>

    <form class="filters" (ngSubmit)="applyCustom()" aria-label="Report period">
      <div class="presets" role="group" aria-label="Quick periods">
        @for (preset of presets; track preset.key) {
          <button type="button" class="secondary small" [attr.aria-pressed]="activePreset() === preset.key"
            (click)="choosePreset(preset.days)">{{ preset.label }}</button>
        }
      </div>
      <label>
        From
        <input type="date" name="from" [(ngModel)]="draftFrom" [attr.aria-invalid]="!!rangeError()"
          aria-describedby="range-error" />
      </label>
      <label>
        To
        <input type="date" name="to" [(ngModel)]="draftTo" [attr.aria-invalid]="!!rangeError()"
          aria-describedby="range-error" />
      </label>
      <button type="submit" class="secondary">Apply</button>
      <label>
        Job posting
        <select name="posting" (change)="changePosting($event)" [disabled]="!postings()">
          <option value="" [selected]="!postingId()">All postings</option>
          @for (p of postings() ?? []; track p.id) {
            <option [value]="p.id" [selected]="p.id === postingId()">{{ p.title }}</option>
          }
        </select>
      </label>
    </form>
    @if (rangeError(); as message) {
      <p class="field-error" id="range-error" role="alert">{{ message }}</p>
    }
    @if (ignoredQuery()) {
      <p class="notice" role="status">The period in the link was not valid, so the last 90 days are shown.</p>
    }
    @if (postingsError(); as message) {
      <p class="notice" role="status">Job postings could not be loaded ({{ message }}); the report covers all postings.</p>
    }

    @if (error(); as message) {
      <p class="error" role="alert">
        {{ message }}
        <button type="button" class="secondary" (click)="reload()">Try again</button>
      </p>
    } @else if (report(); as report) {
      <p class="muted summary" aria-live="polite">
        {{ report.applications }} {{ report.applications === 1 ? 'application' : 'applications' }} submitted
        {{ report.range.from }} – {{ report.range.to }} (UTC, {{ days() }} days)
        · {{ report.posting ? report.posting.title : 'all postings' }}
      </p>

      @if (report.applications === 0) {
        <p class="muted">No applications were submitted in this period. Choose a longer period or another posting.</p>
      } @else {
        @if (report.applications < smallCohort) {
          <p class="notice">Few applications in this view: percentages move a lot with each candidate.</p>
        }

        <section aria-labelledby="funnel-heading">
          <h2 id="funnel-heading">Funnel</h2>
          <ol class="funnel">
            @for (row of rows(); track row.stage) {
              <li [attr.data-stage]="row.stage">
                <span class="stage">{{ row.label }}</span>
                <span class="bar" aria-hidden="true"><span [style.width.%]="row.barPercent"></span></span>
                <span class="value">{{ row.reached }} · {{ row.rate }}</span>
              </li>
            }
          </ol>

          <div class="table-wrap">
            <table>
              <caption class="visually-hidden">Applications reaching each stage</caption>
              <thead>
                <tr>
                  <th scope="col">Stage</th>
                  <th scope="col">Reached</th>
                  <th scope="col">Of submitted</th>
                  <th scope="col">From previous stage</th>
                  <th scope="col">Did not continue</th>
                  <th scope="col">Median time to reach</th>
                  <th scope="col">90th percentile</th>
                </tr>
              </thead>
              <tbody>
                @for (row of rows(); track row.stage) {
                  <tr [attr.data-stage]="row.stage">
                    <th scope="row">{{ row.label }}</th>
                    <td>{{ row.reached }}</td>
                    <td>{{ row.rate }}</td>
                    <td>{{ row.conversion }}</td>
                    <td>{{ row.lostFromPrevious ?? '–' }}</td>
                    <td>{{ row.median }}</td>
                    <td>{{ row.p90 }}</td>
                  </tr>
                }
              </tbody>
            </table>
          </div>
          <p class="muted small-print">
            “Reached” counts applications that ever entered the stage, including ones rejected later. Times run from
            submission to the first move into the stage, in calendar hours.
          </p>
        </section>

        <div class="two-col">
          <section aria-labelledby="now-heading">
            <h2 id="now-heading">Where they are now</h2>
            <dl class="now">
              @for (item of current(); track item.stage) {
                <div [attr.data-stage]="item.stage">
                  <dt>{{ item.label }}</dt>
                  <dd>{{ item.count }}</dd>
                </div>
              }
            </dl>
          </section>

          <section aria-labelledby="exits-heading">
            <h2 id="exits-heading">Exits</h2>
            @if (exits().rows.length === 0) {
              <p class="muted">No application in this view was rejected or withdrawn.</p>
            } @else {
              <p class="muted">{{ exits().rejected }} rejected, {{ exits().withdrawn }} withdrawn, by the stage they left.</p>
              <table>
                <thead>
                  <tr>
                    <th scope="col">Left at</th>
                    <th scope="col">Rejected</th>
                    <th scope="col">Withdrawn</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of exits().rows; track row.stage) {
                    <tr [attr.data-stage]="row.stage">
                      <th scope="row">{{ row.label }}</th>
                      <td>{{ row.rejected }}</td>
                      <td>{{ row.withdrawn }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            }
          </section>
        </div>
      }
      <p class="muted small-print">Generated {{ report.generatedAt | date: 'medium' }}.</p>
    } @else {
      <p class="muted">Loading report…</p>
    }
  `,
  styles: `
    .filters {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-end;
      gap: 0.75rem 1rem;
      margin-bottom: 0.75rem;
    }
    .filters label {
      display: inline-flex;
      align-items: center;
      gap: 0.5rem;
    }
    .filters input,
    .filters select {
      width: auto;
      max-width: 100%;
    }
    .presets {
      display: flex;
      flex-wrap: wrap;
      gap: 0.25rem;
      width: 100%;
    }
    button.small {
      padding: 0.2rem 0.5rem;
      font-size: 0.8125rem;
    }
    button[aria-pressed='true'] {
      background: var(--tf-info-bg);
      border-color: var(--tf-info);
      color: var(--tf-info);
    }
    .field-error {
      color: var(--tf-danger);
      font-size: 0.875rem;
    }
    .summary {
      margin: 0.5rem 0 1rem;
    }
    h2 {
      font-size: 1.125rem;
    }
    .funnel {
      list-style: none;
      margin: 0 0 1rem;
      padding: 0;
      display: grid;
      gap: 0.375rem;
    }
    .funnel li {
      display: grid;
      grid-template-columns: 6.5rem minmax(0, 1fr) 7.5rem;
      align-items: center;
      gap: 0.5rem;
    }
    .bar {
      display: block;
      height: 1rem;
      background: var(--tf-bg);
      border: 1px solid var(--tf-border);
      border-radius: 3px;
      overflow: hidden;
    }
    .bar span {
      display: block;
      height: 100%;
      background: var(--tf-primary);
    }
    .value {
      font-variant-numeric: tabular-nums;
    }
    .table-wrap {
      overflow-x: auto;
    }
    td {
      font-variant-numeric: tabular-nums;
    }
    .small-print {
      font-size: 0.8125rem;
    }
    .two-col {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(16rem, 1fr));
      gap: 1.5rem;
    }
    .now {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(7rem, 1fr));
      gap: 0.5rem;
      margin: 0;
    }
    .now div {
      border: 1px solid var(--tf-border);
      border-radius: 4px;
      padding: 0.375rem 0.5rem;
      background: var(--tf-surface);
    }
    .now dt {
      font-size: 0.8125rem;
      color: var(--tf-muted);
    }
    .now dd {
      margin: 0;
      font-size: 1.25rem;
      font-variant-numeric: tabular-nums;
    }
  `,
})
export class FunnelReportComponent {
  private readonly api = inject(ReportsApi);
  private readonly postingsApi = inject(JobPostingsApi);
  private readonly router = inject(Router);
  private readonly organizations = inject(OrganizationContext);
  private readonly now = new Date();

  /** `?from=&to=&posting=`, bound by the router. */
  readonly from = input<string | undefined>();
  readonly to = input<string | undefined>();
  readonly posting = input<string | undefined>();

  readonly presets = RANGE_PRESETS;
  readonly smallCohort = SMALL_COHORT;

  private readonly query = computed(() => rangeFromQuery(this.from(), this.to(), this.now));
  readonly range = computed<DateRange>(() => this.query().range, {
    equal: (a, b) => a.from === b.from && a.to === b.to,
  });
  readonly ignoredQuery = computed(() => this.query().ignored);
  readonly days = computed(() => rangeDays(this.range()));
  readonly activePreset = computed(() => matchingPreset(this.range(), this.now));

  readonly postings = signal<JobPosting[] | null>(null);
  readonly postingsError = signal<string | null>(null);
  /** The posting from the URL once it is known to exist; otherwise all postings. */
  readonly postingId = computed(() => {
    const wanted = this.posting();
    const list = this.postings();
    if (!wanted || !list) {
      return null;
    }
    return list.some((p) => p.id === wanted) ? wanted : null;
  });

  readonly report = signal<FunnelReport | null>(null);
  readonly error = signal<string | null>(null);
  readonly rangeError = signal<string | null>(null);
  private readonly reloads = signal(0);

  readonly rows = computed(() => {
    const report = this.report();
    return report ? toFunnelRows(report) : [];
  });
  readonly current = computed(() => {
    const report = this.report();
    return report ? toCurrentStages(report) : [];
  });
  readonly exits = computed(() => {
    const report = this.report();
    return report ? summarizeExits(report) : { rows: [], rejected: 0, withdrawn: 0 };
  });

  draftFrom = '';
  draftTo = '';

  constructor() {
    effect(() => {
      const range = this.range();
      this.draftFrom = range.from;
      this.draftTo = range.to;
    });

    effect((onCleanup) => {
      const organizationId = this.organizations.activeId();
      if (!organizationId) {
        return;
      }
      this.postings.set(null);
      this.postingsError.set(null);
      const subscription = this.postingsApi.list(organizationId).subscribe({
        next: (list) => this.postings.set(list),
        error: (error: HttpErrorResponse) => {
          this.postingsError.set(toApiFailure(error).message);
          this.postings.set([]);
        },
      });
      onCleanup(() => subscription.unsubscribe());
    });

    effect((onCleanup) => {
      const organizationId = this.organizations.activeId();
      const range = this.range();
      const postings = this.postings();
      const postingId = this.postingId();
      this.reloads();
      // Wait for the posting list so an unknown `?posting=` is dropped before the request.
      if (!organizationId || postings === null) {
        return;
      }
      this.report.set(null);
      this.error.set(null);
      const subscription = this.api.funnel(organizationId, range, postingId).subscribe({
        next: (report) => this.report.set(report),
        error: (error: HttpErrorResponse) => this.error.set(toApiFailure(error).message),
      });
      onCleanup(() => subscription.unsubscribe());
    });
  }

  choosePreset(days: number): void {
    this.rangeError.set(null);
    this.navigate(presetRange(days, this.now));
  }

  applyCustom(): void {
    const problem = rangeProblem(this.draftFrom, this.draftTo);
    this.rangeError.set(problem);
    if (problem === null) {
      this.navigate({ from: this.draftFrom, to: this.draftTo });
    }
  }

  changePosting(event: Event): void {
    const value = (event.target as HTMLSelectElement).value;
    void this.router.navigate([], { queryParams: { posting: value || null }, queryParamsHandling: 'merge' });
  }

  reload(): void {
    this.reloads.update((n) => n + 1);
  }

  private navigate(range: DateRange): void {
    void this.router.navigate([], { queryParams: { from: range.from, to: range.to }, queryParamsHandling: 'merge' });
  }
}
