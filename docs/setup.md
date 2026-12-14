# Setup guide

How to run TalentForge on your own machine: PostgreSQL and Redis in Docker
Compose, the Spring Boot API and the Angular web app on the host. Everything
uses synthetic data; never load real applicant data into a local setup.

## Requirements

| Tool | Version | Used for |
|---|---|---|
| Docker with Compose v2 | any recent | PostgreSQL 17 with pgvector, Redis 7.4 |
| Java (Temurin or similar) | 21 | API and worker |
| Gradle | 8.14.3 | building the API (the repo has no wrapper; CI pins the same version) |
| Node.js | 20.19 or newer (CI uses 22) | web app |
| Python | 3.11 or newer | fixture generator, demo script, CI helper scripts |

## 1. Databases

```bash
cp infra/compose/.env.example infra/compose/.env
# edit infra/compose/.env: set POSTGRES_PASSWORD and TALENTFORGE_DEMO_PASSWORD (12+ characters)
docker compose -f infra/compose/compose.yaml up -d --wait
```

Both services listen on `127.0.0.1` only. The first start creates the
database and the `vector` extension (`infra/compose/initdb/`). The API creates
all tables itself with Flyway when it starts.

## 2. API

```bash
gradle :services:api:bootJar
set -a; . infra/compose/.env; set +a
SPRING_PROFILES_ACTIVE=demo java -jar services/api/build/libs/api-0.1.0-SNAPSHOT.jar
```

- It listens on `API_PORT` (default 8080). Ready when the log shows
  `Started TalentForgeApiApplication`; with the `demo` profile it then logs
  `demo accounts ready (N created)`.
- `curl localhost:8080/actuator/health` answers
  `{"status":"UP","groups":["liveness","readiness"]}` once PostgreSQL and
  Redis are both reachable.
- Without the `demo` profile no accounts are created. The `demo` profile
  creates the synthetic organization **Northwind Talent** (`northwind-talent`)
  with one account per role, all with the password in
  `TALENTFORGE_DEMO_PASSWORD`; nothing is seeded while it is empty. Restarting
  with the profile never changes existing accounts.

| Account | Role |
|---|---|
| `admin@northwind.example.org` | admin (everything, incl. privacy and retention) |
| `recruiter@northwind.example.org` | recruiter |
| `manager@northwind.example.org` | hiring manager (approves requisitions, reviews AI summaries) |
| `interviewer@northwind.example.org` | interviewer |

The full permission matrix is in [security/role-permissions.md](security/role-permissions.md).

### Configuration

| Variable | Default | Meaning |
|---|---|---|
| `POSTGRES_HOST` / `POSTGRES_PORT` / `POSTGRES_DB` | `localhost` / `5432` / `talentforge` | database |
| `POSTGRES_USER` / `POSTGRES_PASSWORD` | `talentforge` / empty | database credentials |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis |
| `API_PORT` | `8080` | HTTP port |
| `SESSION_COOKIE_SECURE` | `false` | set `true` whenever the API is served over HTTPS |
| `TALENTFORGE_DEMO_PASSWORD` | empty | demo account password (`demo` profile only) |
| `TALENTFORGE_SUMMARY_MODEL` | `mock` | `mock` or `off` ([ai-summaries.md](ai-summaries.md)) |
| `TALENTFORGE_SUMMARY_DAILY_TOKENS` | `200000` | summary token budget per organization per UTC day |
| `TALENTFORGE_RETENTION_APPLICATION_DAYS` / `_RESUME_DAYS` | `365` / `180` | retention until an admin saves a policy ([privacy.md](privacy.md)) |
| `TALENTFORGE_RETENTION_BATCH_LIMIT` | `1000` | most rows of each kind one retention run deletes |
| `TALENTFORGE_RETENTION_CRON` | `0 30 3 * * *` | daily retention (UTC); `-` switches it off |

Sessions last 8 hours (`TF_SESSION` cookie, HttpOnly, SameSite=Lax). Every
write needs the `XSRF-TOKEN` cookie echoed in the `X-XSRF-TOKEN` header; the
token changes at sign-in, so clients call `GET /v1/auth/csrf` again after it.

## 3. Web app

```bash
cd apps/web
npm ci
npm start      # http://localhost:4200, /v1 is proxied to http://localhost:8080
```

Sign in with one of the demo accounts. The public careers site is at
`http://localhost:4200/careers/northwind-talent`.

## 4. Check it

```bash
TALENTFORGE_DEMO_PASSWORD=... python3 scripts/demo.py
```

The [demo script](demo.md) walks the whole hiring flow through the API and
prints one line per check; it exits 0 when everything passed.

## Tests

| What | Command |
|---|---|
| API and worker unit/slice tests | `gradle build` (from the repo root) |
| API tests on real PostgreSQL | see [security/integration-tests.md](security/integration-tests.md) |
| Web typecheck, unit tests, accessibility audit, build | `cd apps/web && npm run typecheck && npm test && npm run build` |
| Fixture generator | `cd packages/fixtures && python3 -m unittest discover -s tests -t .` |
| Python lint and CI helper tests | `ruff check .` and `python3 -m unittest discover -s scripts` |

GitHub Actions (`.github/workflows/ci.yml`) runs all of these on every push
to `main` and every pull request, plus a boot check of the built API against
PostgreSQL with pgvector and Redis.

## Synthetic data

`packages/fixtures` generates larger synthetic data sets (3 organizations,
jobs, applications in every stage, interviews and scorecards) as JSON; see its
[README](../packages/fixtures/README.md). The API does not import them yet;
the demo profile and the demo script create everything they need through the
API.

## Stopping and resetting

```bash
docker compose -f infra/compose/compose.yaml down        # keeps the data
docker compose -f infra/compose/compose.yaml down -v     # deletes the database volume
```

After `down -v`, start the API with the `demo` profile again to recreate the
schema and the demo accounts.
