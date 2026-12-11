# Retention and erasure

Applicant data is kept only as long as it is needed. Two mechanisms remove it:

- **Retention runs** delete applicant data a fixed time after the application
  ended. They run every day and can also be started by an admin.
- **Erasure** removes one applicant and everything about them at once, for
  example when the person asks for it.

Both need the `privacy:manage` permission, which only admins have. Every
deletion is recorded, with IDs and counts only.

## What retention removes

Retention only touches applications whose stage is `rejected` or `withdrawn`.
The clock starts at the last stage change (`applications.stage_changed_at`).

| After | What is deleted |
|---|---|
| `resumeDays` (default 180) | the application's resume (`application_documents`) |
| `applicationDays` (default 365) | the application, with its interviews, interviewer assignments, scorecards and ratings, AI summaries and stage history |
| same run | applicants left without any application |

Hired applications are not touched: hired people move to the HR system, which
has its own rules. Applications still in the pipeline are never removed, and
an application that is reconsidered (rejected → screening) starts a new clock.

### Retention policy

Each organization can set its own periods; until it does, the defaults from
`application.yml` apply.

| Field | Rule |
|---|---|
| `applicationDays` | whole number, 30–1095 |
| `resumeDays` | whole number, 30–1095, not more than `applicationDays` |

```
GET /v1/organizations/{id}/privacy/retention-policy
PUT /v1/organizations/{id}/privacy/retention-policy
    { "applicationDays": 365, "resumeDays": 120, "version": 3 }
```

`GET` returns `isDefault: true` and `version: null` while the defaults apply.
`PUT` sends the `version` last read (`null` for the first policy). If someone
saved a policy in between, the answer is **409 `stale_version`**; invalid
periods give **422** with one entry per field. The database repeats the range
and order rules as CHECK constraints.

### Running retention

```
POST /v1/organizations/{id}/privacy/retention-runs      { "dryRun": true }   → 201
GET  /v1/organizations/{id}/privacy/retention-runs                           → latest 50
```

A dry run counts what a real run would delete and changes nothing. Every run,
dry or not, is stored in `retention_runs` with the periods used, the two
cut-off times (`applicationsClosedBefore`, `resumesClosedBefore`), the counts
and `moreDue`.

One run deletes at most `retention-batch-limit` rows of each kind (default
1,000). When a limit is reached `moreDue` is true and the next run continues.

The scheduler runs retention for every organization at 03:30 UTC, each
organization in its own transaction. Scheduled runs have `source: "scheduled"`
and no requester.

### Safety under concurrency

- One run per organization at a time, across API instances: a transaction-level
  advisory lock. A manual run that finds it taken gets **409
  `retention_run_in_progress`**; a scheduled one skips that organization.
- Rows are locked (`FOR UPDATE SKIP LOCKED`) before they are deleted, and the
  delete repeats the condition (closed stage, old enough). An application being
  moved back into the pipeline at the same moment is skipped, never deleted.
- Applicants are deleted only if, in a fresh statement after their row is
  locked, they still have no application. Someone in the middle of applying
  holds a lock on their applicant row and is skipped.

## Erasing one applicant

```
POST /v1/organizations/{id}/applicants/{applicantId}/erasure
     { "reason": "applicant_request" }        → 201 (erased now)
                                              → 200 + Idempotent-Replayed: true (already erased)
GET  /v1/organizations/{id}/privacy/erasures  → latest 50
```

`reason` is `applicant_request`, `duplicate` or `entered_in_error` (422
otherwise). Erasure removes the applicant row; every application, resume,
interview, scorecard, AI summary and stage history entry of that applicant
goes with it, whatever the stage. An unknown applicant is **404 `not_found`**.

The applicant row is locked first, so concurrent requests produce one erasure
and the others get the same record back. A unique key on
`(organization_id, applicant_id)` in `applicant_erasures` backs this up.

## What the records keep

`retention_runs` and `applicant_erasures` (Flyway V12) hold IDs, reasons,
periods, times and counts. They never hold names, emails, file names or
feedback text, so a deletion record does not bring the data back. Both tables
are append-only: a trigger refuses updates and deletes, except when the whole
organization is deleted.

`applicant_erasures.summary_tokens_today` keeps the model tokens of summaries
made earlier the same UTC day. The daily summary budget counts them, so
erasing an applicant does not give an organization more summary tokens.

Logs carry IDs and counts only. A failed scheduled run logs the exception class,
not its message, because database messages can quote row values.

## Configuration

| Property | Env | Default |
|---|---|---|
| `talentforge.privacy.default-application-days` | `TALENTFORGE_RETENTION_APPLICATION_DAYS` | 365 |
| `talentforge.privacy.default-resume-days` | `TALENTFORGE_RETENTION_RESUME_DAYS` | 180 |
| `talentforge.privacy.retention-batch-limit` | `TALENTFORGE_RETENTION_BATCH_LIMIT` | 1000 |
| `talentforge.privacy.retention-cron` | `TALENTFORGE_RETENTION_CRON` | `0 30 3 * * *` (UTC); `-` turns it off |

The API refuses to start if the default periods break the policy rules.

## Tests

- `PrivacyControllerTest` covers the HTTP contract (permissions, CSRF,
  versions, 422 fields, runs, dry runs, the run lock, erasure replays).
- `RetentionRulesTest` covers the rules below it: periods accepted at 30 and
  1,095 days and refused one past; cut-offs exactly the period before the run
  start to the microsecond (across a leap day); deletions in the order
  resumes → applications → applicants left without applications; "more due"
  only when a step filled the batch; a run never finishing before it started;
  the scheduler going on after one organization fails and logging only the
  exception class; erasure counting summary tokens from the start of the UTC
  day and logging IDs and counts only.
- The SQL itself was checked live on PostgreSQL 17 (see the session log).

## Known limits

- Backups are outside TalentForge. Deleted rows stay in database backups until
  those expire, so backup retention must be no longer than the periods here.
- If retention deletes an applicant at the exact moment the same person applies
  again with the same email, the new application fails and they need to
  submit it again.
- There is no web screen for these endpoints yet.
