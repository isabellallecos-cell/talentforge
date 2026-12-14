# Runbooks

Short procedures for operating TalentForge. Each one says how to notice the
problem, what to check and what to do. Commands assume the local setup from
[setup.md](setup.md) (API on `localhost:8080`); for another host, change the
URL. API calls that write need a signed-in session and the CSRF header — the
helper in `scripts/demo.py` (`Client`) shows how.

## Health checks

| Endpoint | Healthy answer | Use for |
|---|---|---|
| `GET /actuator/health/liveness` | `{"status":"UP"}` | restart the process if this fails |
| `GET /actuator/health/readiness` | `{"status":"UP"}` | send traffic only when this is UP |
| `GET /actuator/health` | `{"status":"UP","groups":["liveness","readiness"]}` | overall; includes PostgreSQL and Redis |
| `GET /v1/auth/me` without a session | 401 | the security chain is in place |

Details are never shown (`show-details: never`); look at the API log for the
failing component.

## API does not start

1. Read the end of the log. The usual causes:
   - `Connection refused` / `password authentication failed` — PostgreSQL is
     down or `POSTGRES_*` differ from `infra/compose/.env`. Check with
     `docker compose -f infra/compose/compose.yaml ps`.
   - `Migration ... failed` or `Validate failed` (Flyway) — the database has a
     migration the code does not know, or a migration file was edited after it
     ran. Never edit an applied migration; add a new `V<n>__*.sql`.
   - `Schema-validation: missing table/column` (Hibernate) — migrations did
     not run against this database; make sure `spring.flyway.enabled` was not
     turned off.
   - `type "vector" does not exist` — the PostgreSQL server has no pgvector.
     Use the `pgvector/pgvector` image from Compose.
2. Start it again; Flyway resumes from the last applied migration.

## Health is DOWN but the API answers

Redis is part of the health check. If `/actuator/health` is DOWN while
`/v1/auth/me` still answers 401, check Redis
(`docker compose -f infra/compose/compose.yaml ps redis`) and `REDIS_HOST`/`REDIS_PORT`.

## Nobody can sign in

- **Demo accounts missing** — the API was started without
  `SPRING_PROFILES_ACTIVE=demo` or with an empty `TALENTFORGE_DEMO_PASSWORD`
  (the log says `skipping demo accounts`). Restart with both set. The seeder
  never changes existing accounts, so a different password on a later start
  does not apply: reset the database or keep the first password.
- **Every write answers 403** — the client sends no or an old CSRF token. The
  token changes at sign-in; call `GET /v1/auth/csrf` after signing in and send
  the `XSRF-TOKEN` cookie value as `X-XSRF-TOKEN`.
- **Signed out after deploying behind HTTPS** — set `SESSION_COOKIE_SECURE=true`
  only when browsers reach the API over HTTPS; with it on plain HTTP the
  session cookie is never sent back.
- **A user sees 404 for an organization they belong to** — their membership
  was removed or is in another organization; membership is read on every
  request ([security/role-permissions.md](security/role-permissions.md)).

## Conflicts reported by users

These are expected answers, not faults:

| Code | Meaning | What the user does |
|---|---|---|
| 409 `stale_version` | someone else changed the record first | reload and repeat the change |
| 409 `invalid_transition` | that stage or status move is not allowed from the current one | pick an allowed move (`allowedStages` / `allowedActions`) |
| 409 `scheduling_conflict` | an interviewer or the candidate already has an interview then | choose another time; the response lists the clashing times |
| 409 `interview_not_started` | feedback was submitted before the interview began | submit after the start time |
| 409 `summary_outdated` | feedback changed after the draft was made | request a new draft |
| 403 `self_review` | the person who asked for a summary tried to review it | another admin or hiring manager reviews it |

## AI summaries unavailable

- **503 `model_unavailable`** — `TALENTFORGE_SUMMARY_MODEL=off`, or the model
  failed. Recruiters keep working from the submitted scorecards; nothing else
  depends on summaries. Set the variable back to `mock` and restart to enable
  drafts again.
- **429 `budget_exceeded`** — the organization used its daily token budget
  (`TALENTFORGE_SUMMARY_DAILY_TOKENS`, UTC day). It resets at 00:00 UTC.
  Raise the variable and restart only if the higher spend is intended.
- **502 `model_output_invalid`** — the model answered with output that broke the citation rules;
  nothing was stored. Asking again is safe.

Summaries never change an application; see [ai-summaries.md](ai-summaries.md).

## Retention job

The scheduler deletes closed applications and old resumes for every
organization at 03:30 UTC ([privacy.md](privacy.md)).

**Check that it runs** (as an admin):

```
GET /v1/organizations/{id}/privacy/retention-runs
```

The newest run should be from today with `source: "scheduled"`. If none is:

1. Is `TALENTFORGE_RETENTION_CRON` set to `-` (off) or to another time?
2. Search the API log for `retention`; a failing organization is logged with
   the exception class and the other organizations still run.
3. Run it by hand — dry run first, it changes nothing:

```
POST /v1/organizations/{id}/privacy/retention-runs   {"dryRun": true}
POST /v1/organizations/{id}/privacy/retention-runs   {"dryRun": false}
```

- `moreDue: true` — more rows were due than `TALENTFORGE_RETENTION_BATCH_LIMIT`;
  run again (or let tomorrow's run continue).
- 409 `retention_run_in_progress` — another run for that organization holds
  the lock; wait for it to finish.

Before changing a retention policy, do a dry run with the new periods in mind
and check the counts; deleted rows cannot be restored from the application.

## Applicant asks to be erased

1. Find the applicant ID (pipeline board or application detail).
2. As an admin:

   ```
   POST /v1/organizations/{id}/applicants/{applicantId}/erasure   {"reason": "applicant_request"}
   ```

   201 = erased now; 200 with `Idempotent-Replayed: true` = it was already
   erased. Everything of that applicant goes: applications in any stage,
   resumes, interviews, scorecards, AI summaries and stage history.
3. Confirm with `GET /v1/organizations/{id}/privacy/erasures`; the record keeps
   IDs, reason, actor and counts only.

## Backups and restores

All state is in PostgreSQL (Redis holds nothing that must survive). Back up
with `pg_dump` of the TalentForge database and restore into an empty database
of the same PostgreSQL major version with pgvector; then start the API, which
validates the schema and applies any newer migrations.

Restoring an older backup brings back applicants erased after it was taken.
Keep erasure requests on record outside the database (the request that asked
for it) and repeat those made after the backup time before opening the system
to users; retention catches up by itself on its next run.

## Local reset

```bash
docker compose -f infra/compose/compose.yaml down -v
docker compose -f infra/compose/compose.yaml up -d --wait
SPRING_PROFILES_ACTIVE=demo java -jar services/api/build/libs/api-0.1.0-SNAPSHOT.jar
```

This deletes every record, including demo runs.
