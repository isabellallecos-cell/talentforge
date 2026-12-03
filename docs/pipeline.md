# Hiring pipeline: application stages

Every application starts as `submitted` when the applicant applies on the
careers site. Recruiters and admins (`candidates:manage`) then move it through
the pipeline; hiring managers see the same application and its history
(`candidates:view`) but cannot move it. Interviewers get 403.

```
submitted ─▶ screening ─▶ interview ─▶ offer ─▶ hired
                 ▲ ◀─back──┘     ▲ ◀─back─┘
                 │               │
   rejected ─reconsider─┘        any active stage ─▶ rejected | withdrawn
```

| From | Allowed moves |
|---|---|
| `submitted` | `screening`, `rejected`, `withdrawn` |
| `screening` | `interview`, `rejected`, `withdrawn` |
| `interview` | `offer`, `screening` (back), `rejected`, `withdrawn` |
| `offer` | `hired`, `interview` (back), `rejected`, `withdrawn` |
| `rejected` | `screening` (reconsider) |
| `hired`, `withdrawn` | none — final |

Stages cannot be skipped. A **reason is required** for every move except one
step forward: stepping back, rejecting, withdrawing and reconsidering a
rejection. The rules live in `ApplicationPipeline` (no I/O, unit tested in
`ApplicationPipelineTest`).

## Data (Flyway V6)

| Table | Rules |
|---|---|
| `applications` | `status` renamed to `stage` with a CHECK on the seven values; `stage_changed_at` (backfilled from `submitted_at`); index on organization + posting + stage for the pipeline board. |
| `stage_transitions` | One row per move: actor, `from_stage`, `to_stage`, optional `reason`, the application `version` the move produced, time. Composite FK keeps it in the application's organization. CHECKs: from ≠ to, reason not blank, reason required for `rejected`/`withdrawn`. `UNIQUE (application_id, version)`. Append-only trigger (UPDATE refused, DELETE only by cascade). |

## API

| Request | Permission | Result |
|---|---|---|
| `GET /v1/organizations/{id}/applications/{aid}` | `candidates:view` | Application with applicant contact details, `stage`, `stageChangedAt`, `version` and `allowedStages` (the moves the caller can make now; empty without `candidates:manage`) |
| `POST /v1/organizations/{id}/applications/{aid}/stage` | `candidates:manage` | Body `{stage, version, reason?}` → the updated application |
| `GET /v1/organizations/{id}/applications/{aid}/stage-transitions` | `candidates:view` | History in version order: `fromStage`, `toStage`, `actor {id, displayName}`, `reason`, `version`, `at` |
| `GET /v1/organizations/{id}/jobs/{pid}/applications[?stage=]` | `candidates:view` | Pipeline board for one posting: `posting {id, title, status}`, `counts` for all seven stages (whole posting, whatever the filter), `applications` (cards: applicant name only, `stage`, `stageChangedAt`, `submittedAt`, `version`, `allowedStages`; longest in stage first; at most 500, then `truncated: true`). Unknown stage → 422, unknown posting → 404 |

Errors: unknown application or another organization's → 404; unknown stage,
missing version, missing reason or a reason over 2000 characters → 422
`validation_failed` with the field; a move the pipeline does not allow → 409
`invalid_transition`; an older `version` than stored, or a concurrent move
detected at write time → 409 `stale_version` (nothing is written). Logs carry
IDs and stage names only — never applicant details or reasons.

## Pipeline board (web)

`/pipeline?posting=&stage=` shows one column per stage for the chosen posting
(default: the first open one). Each card offers exactly the card's
`allowedStages` as buttons — forward first, then back, reject and withdraw —
so the board works from the keyboard; there is no drag and drop. Moves that
need a reason open an inline reason field (the browser mirrors the reason
rule; the API checks again). Every move sends the card's `version`; on
`stale_version` or `invalid_transition` the board reloads and says the card
was changed by someone else. Hiring managers see the board without buttons;
interviewers have no Pipeline link and get 403 from the API. Cards show names
only — contact details stay on the application.
