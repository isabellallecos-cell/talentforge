/** Hiring stages, in pipeline order (`ApplicationStage` on the server). */
export const STAGES = ['submitted', 'screening', 'interview', 'offer', 'hired', 'rejected', 'withdrawn'] as const;
export type Stage = (typeof STAGES)[number];

export const STAGE_LABELS: Record<Stage, string> = {
  submitted: 'Submitted',
  screening: 'Screening',
  interview: 'Interview',
  offer: 'Offer',
  hired: 'Hired',
  rejected: 'Rejected',
  withdrawn: 'Withdrawn',
};

/** One card on the board (`GET /v1/organizations/{id}/jobs/{pid}/applications`). */
export interface PipelineCard {
  id: string;
  applicant: { id: string; fullName: string };
  stage: Stage;
  stageChangedAt: string;
  submittedAt: string;
  version: number;
  /** Moves the caller can make now; empty without `candidates:manage`. */
  allowedStages: Stage[];
}

export interface PipelineBoard {
  posting: { id: string; title: string; status: 'open' | 'closed' };
  /** Every stage, for the whole posting, whatever stage filter was asked for. */
  counts: Record<Stage, number>;
  applications: PipelineCard[];
  truncated: boolean;
}

export interface StageColumn {
  stage: Stage;
  label: string;
  count: number;
  cards: PipelineCard[];
}

export function isStage(value: unknown): value is Stage {
  return typeof value === 'string' && (STAGES as readonly string[]).includes(value);
}

/** `?stage=` from the URL; anything unknown means "all stages". */
export function parseStageFilter(value: string | null | undefined): Stage | null {
  return isStage(value) ? value : null;
}

/**
 * One column per stage in pipeline order. With a stage filter only that
 * column is shown. Cards keep the server's order (longest in stage first).
 */
export function toColumns(board: PipelineBoard, filter: Stage | null): StageColumn[] {
  const stages = filter ? [filter] : [...STAGES];
  return stages.map((stage) => ({
    stage,
    label: STAGE_LABELS[stage],
    count: board.counts[stage] ?? 0,
    cards: board.applications.filter((card) => card.stage === stage),
  }));
}

/**
 * Mirrors `ApplicationPipeline.requiresReason`: only one step forward needs
 * no reason. The server checks again.
 */
export function requiresReason(from: Stage, to: Stage): boolean {
  return (
    to === 'rejected' ||
    to === 'withdrawn' ||
    from === 'rejected' ||
    STAGES.indexOf(to) < STAGES.indexOf(from)
  );
}

export interface MoveOption {
  stage: Stage;
  label: string;
  reasonRequired: boolean;
}

/** Moves offered on a card: forward first, then back, then reject/withdraw. Unknown stages are dropped. */
export function moveOptions(card: PipelineCard): MoveOption[] {
  const rank = (to: Stage): number => {
    if (to === 'rejected') return 2;
    if (to === 'withdrawn') return 3;
    return STAGES.indexOf(to) > STAGES.indexOf(card.stage) || card.stage === 'rejected' ? 0 : 1;
  };
  return card.allowedStages
    .filter(isStage)
    .sort((a, b) => rank(a) - rank(b))
    .map((stage) => ({
      stage,
      label: moveLabel(card.stage, stage),
      reasonRequired: requiresReason(card.stage, stage),
    }));
}

function moveLabel(from: Stage, to: Stage): string {
  if (to === 'rejected') return 'Reject';
  if (to === 'withdrawn') return 'Mark withdrawn';
  if (from === 'rejected') return `Reconsider (back to ${STAGE_LABELS[to].toLowerCase()})`;
  if (STAGES.indexOf(to) < STAGES.indexOf(from)) return `Back to ${STAGE_LABELS[to].toLowerCase()}`;
  return `Move to ${STAGE_LABELS[to].toLowerCase()}`;
}

/** "today", "1 day", "12 days" in the current stage, counted in whole days. */
export function timeInStage(stageChangedAt: string, now: Date): string {
  const changed = new Date(stageChangedAt).getTime();
  if (Number.isNaN(changed)) {
    return '';
  }
  const days = Math.floor((now.getTime() - changed) / 86_400_000);
  if (days < 1) {
    return 'today';
  }
  return days === 1 ? '1 day' : `${days} days`;
}
