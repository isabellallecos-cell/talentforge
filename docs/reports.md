# Recruiting reports

## Funnel

`GET /v1/organizations/{id}/reports/funnel` answers: of the applications
submitted in a period, how many got to each stage, how long that took, and
where the others left.

| Query parameter | Default | Rules |
|---|---|---|
| `from` | 89 days before `to` | ISO date (`2026-11-01`), not after `to` |
| `to` | today (UTC) | ISO date; the range covers at most 366 days, both ends included |
| `postingId` | all postings | must be a posting of the organization, otherwise 404 |

Needs `candidates:view` (admin, recruiter, hiring manager). Interviewers get
403, non-members 404. Badly formed dates or IDs and impossible ranges are
400 `invalid_parameter`.

### What is counted

- **Cohort.** Applications whose `submitted_at` falls in the range, with days
  cut at UTC midnight (`range.timeZone` is always `UTC`). An application stays
  in the cohort of the day it was submitted, so a report for a past month does
  not change when those applications move on, except for the stages they reach
  later.
- **`funnel`.** One step per pipeline stage: `submitted`, `screening`,
  `interview`, `offer`, `hired`. `reached` counts applications that ever
  entered the stage, including ones rejected or withdrawn afterwards. An
  application that was rejected and reconsidered counts once.
  - `conversionFromPrevious` = reached ÷ reached at the previous step (null
    when the previous step has 0); `rateFromSubmitted` = reached ÷ cohort size.
    Fractions are rounded half up to four decimals.
  - `timeToReach` = hours from submission to the **first** move into the
    stage, over the applications that got there (`samples`). `medianHours` and
    `p90Hours` are nearest-rank percentiles, so each is a value that really
    occurred; hours are rounded to one decimal. Null when nobody got there.
- **`currentStages`.** Where the cohort is now, every stage listed (zeros
  included).
- **`exits`.** Applications now rejected or withdrawn, split by the stage they
  left (the `from_stage` of their latest move).

Example (synthetic data used in the live check):

```json
{
  "range": { "from": "2026-11-01", "to": "2026-11-30", "timeZone": "UTC" },
  "posting": null,
  "applications": 6,
  "funnel": [
    { "stage": "submitted", "reached": 6, "conversionFromPrevious": null, "rateFromSubmitted": 1.0, "timeToReach": null },
    { "stage": "screening", "reached": 5, "conversionFromPrevious": 0.8333, "rateFromSubmitted": 0.8333,
      "timeToReach": { "samples": 5, "medianHours": 24.0, "p90Hours": 24.0 } },
    { "stage": "interview", "reached": 3, "conversionFromPrevious": 0.6, "rateFromSubmitted": 0.5,
      "timeToReach": { "samples": 3, "medianHours": 72.0, "p90Hours": 96.0 } },
    { "stage": "offer", "reached": 1, "conversionFromPrevious": 0.3333, "rateFromSubmitted": 0.1667,
      "timeToReach": { "samples": 1, "medianHours": 240.0, "p90Hours": 240.0 } },
    { "stage": "hired", "reached": 1, "conversionFromPrevious": 1.0, "rateFromSubmitted": 0.1667,
      "timeToReach": { "samples": 1, "medianHours": 432.0, "p90Hours": 432.0 } }
  ],
  "currentStages": { "submitted": 1, "screening": 1, "interview": 1, "offer": 0, "hired": 1, "rejected": 1, "withdrawn": 1 },
  "exits": [
    { "fromStage": "submitted", "rejected": 0, "withdrawn": 0 },
    { "fromStage": "screening", "rejected": 0, "withdrawn": 1 },
    { "fromStage": "interview", "rejected": 1, "withdrawn": 0 },
    { "fromStage": "offer", "rejected": 0, "withdrawn": 0 }
  ],
  "generatedAt": "2026-12-08T18:30:00Z"
}
```

### How it is computed

Nothing is stored: every request reads `applications` and `stage_transitions`
(two queries in one repeatable-read, read-only transaction, so a stage move in
between cannot make the numbers disagree) and `FunnelCalculator` does the
arithmetic in memory. Migration V9 adds `applications (organization_id,
submitted_at)` for organization-wide ranges. A range with more than 50,000
applications is refused with 400; ask for a shorter range or one posting.

### Privacy

The response has counts and durations only: no applicant, application,
reviewer or feedback data, and the queries never read applicant columns.
Small cohorts can still let a reader guess an outcome (a posting with one
applicant shows whether that person was hired), so the report is limited to
roles that can already see candidates.

### Web app

`/reports` (nav item **Metrics**, needs `candidates:view`) shows the funnel:

- **Period.** Quick buttons for the last 30, 90 and 365 days (UTC, ending
  today) or a custom From/To. The page checks the same rules as the API (both
  dates, From not after To, at most 366 days) before sending anything. The
  period and the posting live in the URL (`?from=&to=&posting=`), so a view
  can be shared; an invalid period in a link falls back to the last 90 days
  with a notice, and a posting that is not in the organization's list is
  dropped (all postings).
- **Funnel.** A bar per stage (share of the cohort) and a table with reached,
  share of submitted, conversion from the previous stage, how many did not
  continue, and median / 90th percentile time to reach (hours under two days,
  days after that).
- **Where they are now** and **Exits** (rejected / withdrawn by the stage they
  left; stages nobody left are not listed).
- Under five applications the page notes that percentages move a lot with
  each candidate. No applicant appears anywhere on the page.

The page only formats what the API returns (`core/reports/funnel.models.ts`,
covered by `funnel.models.spec.ts`).

### Known limits

- Days are UTC; an organization time zone is not stored yet.
- Time to reach counts calendar hours, not working hours.
- Applications are counted by submission date only; there is no "moved in
  this period" view yet.
