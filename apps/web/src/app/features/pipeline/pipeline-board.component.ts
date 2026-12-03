import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';

import { JobPosting } from '../../core/careers/careers.models';
import { JobPostingsApi } from '../../core/careers/careers.service';
import { toApiFailure } from '../../core/http/api-error';
import { OrganizationContext } from '../../core/organization/organization-context.service';
import {
  MoveOption,
  PipelineBoard,
  PipelineCard,
  STAGES,
  STAGE_LABELS,
  Stage,
  moveOptions,
  parseStageFilter,
  timeInStage,
  toColumns,
} from '../../core/pipeline/pipeline.models';
import { PipelineApi } from '../../core/pipeline/pipeline.service';

/** The move a recruiter is preparing on one card. */
interface PendingMove {
  cardId: string;
  option: MoveOption;
}

/**
 * Applications to one posting as columns per stage. Moves use buttons (no
 * drag and drop) so the board works from the keyboard; every move sends the
 * card's version, and a conflict reloads the board.
 */
@Component({
  selector: 'tf-pipeline-board',
  imports: [DatePipe, FormsModule, RouterLink],
  template: `
    <div class="page-header">
      <h1>Pipeline</h1>
    </div>

    @if (postingsError(); as message) {
      <p class="error" role="alert">{{ message }}</p>
    } @else if (postings(); as postings) {
      @if (postings.length === 0) {
        <p class="muted">No job postings yet. Publish an approved requisition to start receiving applications.</p>
      } @else {
        <div class="filters">
          <label>
            Job posting
            <select (change)="changePosting($event)">
              @for (p of postings; track p.id) {
                <option [value]="p.id" [selected]="p.id === postingId()">
                  {{ p.title }} ({{ p.status === 'open' ? 'open' : 'closed' }}, {{ p.applicationCount }})
                </option>
              }
            </select>
          </label>
          <label>
            Stage
            <select (change)="changeStage($event)">
              <option value="" [selected]="!stageFilter()">All stages</option>
              @for (s of stages; track s) {
                <option [value]="s" [selected]="s === stageFilter()">{{ stageLabels[s] }}</option>
              }
            </select>
          </label>
        </div>

        @if (notice(); as message) {
          <p class="notice" role="status">{{ message }}</p>
        }
        @if (boardError(); as message) {
          <p class="error" role="alert">
            {{ message }}
            <button type="button" class="secondary" (click)="reload()">Reload</button>
          </p>
        } @else if (board(); as board) {
          @if (board.truncated) {
            <p class="notice">Showing the first {{ board.applications.length }} applications. Filter by stage to see the rest.</p>
          }
          <div class="board" role="list" aria-label="Stages">
            @for (column of columns(); track column.stage) {
              <section class="column" role="listitem" [attr.aria-labelledby]="'col-' + column.stage"
                [attr.data-stage]="column.stage">
                <h2 [id]="'col-' + column.stage">
                  {{ column.label }} <span class="count">{{ column.count }}</span>
                </h2>
                @if (column.cards.length === 0) {
                  <p class="muted empty">None</p>
                }
                <ul>
                  @for (card of column.cards; track card.id) {
                    <li class="card" [attr.data-application]="card.id">
                      <strong>{{ card.applicant.fullName }}</strong>
                      <span class="sub">
                        Applied {{ card.submittedAt | date: 'mediumDate' }} ·
                        <span [title]="card.stageChangedAt | date: 'medium'">in stage {{ inStage(card) }}</span>
                      </span>
                      <a class="sub" [routerLink]="['/pipeline/applications', card.id, 'interviews']"
                        [attr.aria-label]="'Interviews: ' + card.applicant.fullName">Interviews</a>
                      @if (pending(); as move) {
                        @if (move.cardId === card.id) {
                          <form class="move-form" (ngSubmit)="confirm(card, move.option)">
                            <label [for]="'reason-' + card.id">
                              Reason for “{{ move.option.label }}”{{ move.option.reasonRequired ? '' : ' (optional)' }}
                            </label>
                            <textarea [id]="'reason-' + card.id" name="reason" rows="2" maxlength="2000"
                              [(ngModel)]="reason" [attr.aria-invalid]="!!reasonError()"
                              [attr.aria-describedby]="'reason-error-' + card.id"></textarea>
                            @if (reasonError(); as err) {
                              <span class="field-error" [id]="'reason-error-' + card.id">{{ err }}</span>
                            }
                            <div class="actions">
                              <button type="submit" [disabled]="busy()">Confirm</button>
                              <button type="button" class="secondary" (click)="cancel()" [disabled]="busy()">Cancel</button>
                            </div>
                          </form>
                        }
                      }
                      @if (pending()?.cardId !== card.id && options(card).length > 0) {
                        <div class="actions">
                          @for (option of options(card); track option.stage) {
                            <button type="button" class="secondary small" [disabled]="busy()"
                              [attr.aria-label]="option.label + ': ' + card.applicant.fullName"
                              (click)="start(card, option)">{{ option.label }}</button>
                          }
                        </div>
                      }
                    </li>
                  }
                </ul>
              </section>
            }
          </div>
        } @else {
          <p class="muted">Loading applications…</p>
        }
      }
    } @else {
      <p class="muted">Loading job postings…</p>
    }
  `,
  styles: `
    .filters {
      display: flex;
      flex-wrap: wrap;
      gap: 1rem;
      margin-bottom: 1rem;
    }
    .filters label {
      display: inline-flex;
      align-items: center;
      gap: 0.5rem;
    }
    .filters select {
      width: auto;
    }
    .board {
      display: grid;
      grid-auto-flow: column;
      grid-auto-columns: minmax(14rem, 1fr);
      gap: 0.75rem;
      overflow-x: auto;
      padding-bottom: 0.5rem;
    }
    .column {
      background: var(--tf-surface);
      border: 1px solid var(--tf-border);
      border-radius: 6px;
      padding: 0.5rem;
    }
    .column h2 {
      font-size: 1rem;
      margin: 0 0 0.5rem;
      display: flex;
      justify-content: space-between;
    }
    .count {
      color: var(--tf-muted);
      font-weight: normal;
    }
    ul {
      list-style: none;
      margin: 0;
      padding: 0;
      display: grid;
      gap: 0.5rem;
    }
    .card {
      border: 1px solid var(--tf-border);
      border-radius: 4px;
      padding: 0.5rem;
      background: var(--tf-bg);
    }
    .sub {
      display: block;
      font-size: 0.8125rem;
      color: var(--tf-muted);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.25rem;
      margin-top: 0.5rem;
    }
    button.small {
      padding: 0.2rem 0.5rem;
      font-size: 0.8125rem;
    }
    .move-form {
      margin-top: 0.5rem;
      display: grid;
      gap: 0.25rem;
    }
    .field-error {
      color: var(--tf-danger);
      font-size: 0.8125rem;
    }
    .empty {
      margin: 0;
    }
  `,
})
export class PipelineBoardComponent {
  private readonly postingsApi = inject(JobPostingsApi);
  private readonly api = inject(PipelineApi);
  private readonly router = inject(Router);
  private readonly organizations = inject(OrganizationContext);

  /** `?posting=` and `?stage=`, bound by the router. */
  readonly posting = input<string | undefined>();
  readonly stage = input<string | undefined>();
  readonly stageFilter = computed(() => parseStageFilter(this.stage()));

  readonly stages = STAGES;
  readonly stageLabels = STAGE_LABELS;
  readonly postings = signal<JobPosting[] | null>(null);
  readonly postingsError = signal<string | null>(null);
  readonly board = signal<PipelineBoard | null>(null);
  readonly boardError = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly pending = signal<PendingMove | null>(null);
  readonly reasonError = signal<string | null>(null);
  readonly busy = signal(false);
  reason = '';
  private readonly reloads = signal(0);
  private readonly now = new Date();

  /** The posting from the URL if it exists, else the first open one, else the first. */
  readonly postingId = computed(() => {
    const list = this.postings();
    if (!list || list.length === 0) {
      return null;
    }
    const wanted = this.posting();
    if (wanted && list.some((p) => p.id === wanted)) {
      return wanted;
    }
    return (list.find((p) => p.status === 'open') ?? list[0]).id;
  });

  readonly columns = computed(() => {
    const board = this.board();
    return board ? toColumns(board, this.stageFilter()) : [];
  });

  constructor() {
    effect((onCleanup) => {
      const organizationId = this.organizations.activeId();
      if (!organizationId) {
        return;
      }
      this.postings.set(null);
      this.postingsError.set(null);
      const subscription = this.postingsApi.list(organizationId).subscribe({
        next: (list) => this.postings.set(list),
        error: (error: HttpErrorResponse) => this.postingsError.set(toApiFailure(error).message),
      });
      onCleanup(() => subscription.unsubscribe());
    });

    effect((onCleanup) => {
      const organizationId = this.organizations.activeId();
      const postingId = this.postingId();
      const stage = this.stageFilter();
      this.reloads();
      if (!organizationId || !postingId) {
        return;
      }
      this.boardError.set(null);
      this.pending.set(null);
      const subscription = this.api.board(organizationId, postingId, stage).subscribe({
        next: (board) => this.board.set(board),
        error: (error: HttpErrorResponse) => this.boardError.set(toApiFailure(error).message),
      });
      onCleanup(() => subscription.unsubscribe());
    });
  }

  options(card: PipelineCard): MoveOption[] {
    return moveOptions(card);
  }

  inStage(card: PipelineCard): string {
    return timeInStage(card.stageChangedAt, this.now);
  }

  changePosting(event: Event): void {
    const value = (event.target as HTMLSelectElement).value;
    this.notice.set(null);
    this.board.set(null);
    void this.router.navigate([], { queryParams: { posting: value || null }, queryParamsHandling: 'merge' });
  }

  changeStage(event: Event): void {
    const value = (event.target as HTMLSelectElement).value;
    this.notice.set(null);
    void this.router.navigate([], { queryParams: { stage: value || null }, queryParamsHandling: 'merge' });
  }

  start(card: PipelineCard, option: MoveOption): void {
    this.notice.set(null);
    if (!option.reasonRequired) {
      this.send(card, option.stage, null);
      return;
    }
    this.reason = '';
    this.reasonError.set(null);
    this.pending.set({ cardId: card.id, option });
  }

  confirm(card: PipelineCard, option: MoveOption): void {
    const reason = this.reason.trim();
    if (option.reasonRequired && reason === '') {
      this.reasonError.set('Enter a reason.');
      return;
    }
    this.send(card, option.stage, reason === '' ? null : reason);
  }

  cancel(): void {
    this.pending.set(null);
    this.reasonError.set(null);
  }

  reload(): void {
    this.reloads.update((n) => n + 1);
  }

  private send(card: PipelineCard, to: Stage, reason: string | null): void {
    const organizationId = this.organizations.activeId();
    if (!organizationId || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.api.move(organizationId, card.id, to, card.version, reason).subscribe({
      next: () => {
        this.busy.set(false);
        this.notice.set(`${card.applicant.fullName} moved to ${STAGE_LABELS[to].toLowerCase()}.`);
        this.reload();
      },
      error: (error: HttpErrorResponse) => {
        this.busy.set(false);
        const failure = toApiFailure(error);
        if (failure.code === 'stale_version' || failure.code === 'invalid_transition') {
          this.notice.set(
            `${card.applicant.fullName} was changed by someone else, so the board was reloaded. Check the card and try again.`,
          );
          this.reload();
        } else if (failure.status === 422 && failure.fields.some((f) => f.field === 'reason')) {
          this.reasonError.set(failure.fields.find((f) => f.field === 'reason')!.message);
        } else {
          this.notice.set(null);
          this.boardError.set(failure.message);
        }
      },
    });
  }
}
