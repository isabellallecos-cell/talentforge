# Concurrency and security tests on PostgreSQL

Most API tests replace the database with in-memory fakes. The suites in
`services/api/src/test/java/com/talentforge/api/it/` instead start the whole
API on a random port, migrate a real PostgreSQL database with Flyway and send
real HTTP requests (own cookie jar per browser, real sessions and CSRF
tokens). Row locks, advisory locks, unique keys and triggers therefore take
part in every test.

## Running them

They are skipped unless `TALENTFORGE_IT_DB_URL` is set:

```bash
TALENTFORGE_IT_DB_URL=jdbc:postgresql://localhost:5432/talentforge_it \
TALENTFORGE_IT_DB_USER=talentforge \
TALENTFORGE_IT_DB_PASSWORD=... \
gradle :services:api:test --tests 'com.talentforge.api.it.*'
```

| Variable | Meaning |
|---|---|
| `TALENTFORGE_IT_DB_URL` | JDBC URL of a test database. Every test creates its own organization with random IDs, slug and emails, so the database can be reused between runs. |
| `TALENTFORGE_IT_DB_USER` / `TALENTFORGE_IT_DB_PASSWORD` | Credentials (user defaults to `talentforge`). |
| `TALENTFORGE_IT_FLYWAY_LOCATIONS` | Optional. Another migrations folder, e.g. `filesystem:/path/to/copy` for a server without pgvector (drop the `CREATE EXTENSION vector` line in the copy). |

Redis is not needed. The scheduled retention job is switched off.

Never point these tests at a database with real candidate data: they write
synthetic organizations, users and applications and do not delete them.

## What they check

`ConcurrentWritesIT` releases several prepared requests at the same moment:

| Race | Expected |
|---|---|
| 12 public applications, two people, each with six spellings of their email | all 202 with the same receipt; 2 applicants and 2 applications; first name kept |
| 8 stage moves from version 0 by two staff sessions | one 200, seven 409 `stale_version`; one stage transition; version 1 |
| 8 bookings of one interviewer for different candidates, overlapping slots | one 201, seven 409 `scheduling_conflict`; one scheduled interview |
| 8 bookings of one candidate with different interviewers | one 201, seven 409 `scheduling_conflict`; one interview, one panel row |

`SessionSecurityIT`:

| Case | Expected |
|---|---|
| Signing in again in the same browser | new session ID and CSRF token; the old session cookie gets 401 |
| A CSRF token fetched before sign-in | refused (403) after sign-in, nothing written |
| Sign-out | the session cookie gets 401 everywhere afterwards |
| Writes without, or with a wrong, CSRF header | 403, nothing written |
| Unknown email, wrong password, disabled account | identical 401 responses |
| Membership removed while a session is open | the next read and write get 404, nothing written |
| An admin of another organization using real IDs | 404 under either organization for application, interviews, scorecards, pipeline, stage change, scheduling and erasure; nothing written |

Removing the advisory scheduling locks or the CSRF token rotation at sign-in
makes four of these tests fail.
