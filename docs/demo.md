# Demo script

`scripts/demo.py` walks through the hiring flow from the README end to end,
using only the public HTTP API and the four demo accounts. It needs the
Python standard library and nothing else, and it changes data only through
the same endpoints the web app uses.

```bash
TALENTFORGE_DEMO_PASSWORD=... python3 scripts/demo.py                 # API on http://localhost:8080
TALENTFORGE_DEMO_PASSWORD=... python3 scripts/demo.py --api http://localhost:8089
```

Start the API with `SPRING_PROFILES_ACTIVE=demo` and the same
`TALENTFORGE_DEMO_PASSWORD` first ([setup.md](setup.md)). The password is
only read from the environment and never printed.

## What it does

| Step | Who | What is checked |
|---|---|---|
| 1. Requisition approval | recruiter, hiring manager | a draft is submitted; the submitter's own approval is refused (403); the hiring manager approves it |
| 2. Careers site | recruiter, anonymous visitor | the approved job is published and appears on the public careers API without internal fields |
| 3. Application | anonymous visitor | a fictional applicant applies with privacy consent; applying again returns the same receipt |
| 4. Pipeline | recruiter | the application appears on the board, moves to screening and interview; a move with a stale version is refused (409 `stale_version`) |
| 5. Interview | recruiter | a 15-minute video interview in Europe/Madrid at the next whole minute; an overlapping booking for the same interviewer is refused (409 `scheduling_conflict`) |
| 6. Scorecard | interviewer | a draft scorecard (four criteria, recommendation, summary); after the interview has started, it is submitted |
| 7. AI summary draft | recruiter | the mock model's draft is labelled as a draft, every point cites submitted feedback, recommendations are not evidence, asking again returns the same draft |
| 8. Summary review | recruiter, hiring manager | the requester can't review their own draft (403); the hiring manager approves it; the application has not moved |
| 9. Decision | recruiter | a person moves the application to offer, with a reason |
| 10. History and reports | recruiter, admin | stage history lists every move with its actor; requisition history shows create, submit, approve; today's funnel report for the job counts the application at offer |

Each run creates its own requisition (`Data Engineer (demo <run id>)`) and
applicant (`jordan.<run id>@applicants.example.org`), so it can run again on
the same database and the run can be followed in the web app afterwards.

Step 6 waits for the interview to start, usually under a minute: scorecards
can only be submitted once an interview has begun, and interviews can only be
booked in the future.

## Output and exit codes

One line per check (`ok` or `FAIL` with the HTTP status and error body), then
`N passed, M failed`.

| Exit code | Meaning |
|---|---|
| 0 | every check passed |
| 1 | at least one check failed, or the walkthrough stopped part way |
| 2 | nothing could be checked: no password, API unreachable, or sign-in refused |

## Running it again soon after

The demo interviewer keeps the interview of the previous run (15 minutes). A
run started inside that slot schedules its interview when the earlier one
ends if that is within `--wait-limit` seconds (default 90); otherwise it
stops at step 5 with the time the interviewer is free again:

```
Demo stopped: the demo interviewer is booked by an earlier run until 22:24 UTC; run again after that
```

Pass `--wait-limit 1000` to wait instead.

## Presenting it in the web app

The same flow by hand, signed in at `http://localhost:4200`:

1. **recruiter** — Requisitions → New requisition with Morgan Manager as hiring manager, save it and submit it for approval
2. **manager** — Requisitions → open it → approve
3. **recruiter** — open the requisition → Publish to careers site
4. visitor — `/careers/northwind-talent` → the job → Apply for this job (tick the privacy consent)
5. **recruiter** — Pipeline → the job → move the card to screening, then interview → Interviews → Schedule interview with Indy Interviewer
6. **interviewer** — Interviews → Your feedback (once the start time has passed) → Submit…
7. **recruiter** — Metrics shows the funnel; summaries and their review are API only for now (see [ai-summaries.md](ai-summaries.md))
