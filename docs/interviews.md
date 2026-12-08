# Interview scheduling

Recruiters and admins (`candidates:manage`) schedule interviews for an
application and assign interviewers from the same organization. Hiring
managers see an application's interviews (`candidates:view`). Interviewers see
only the interviews they are assigned to (`interviews:view-assigned`).

## Time zones

People agree on a wall-clock time in a place ("Tuesday 14:30 in Madrid"), so a
request sends the **local time without an offset** plus an **IANA time zone**:

```json
{
  "title": "Technical interview",
  "format": "video",
  "location": "https://meet.example.test/abc",
  "startsAt": "2026-12-10T14:30",
  "timeZone": "Europe/Madrid",
  "durationMinutes": 60,
  "interviewerIds": ["…"]
}
```

- Only region zones are accepted (`Europe/Madrid`, `America/Bogota`, `UTC`),
  not bare offsets such as `+01:00`, because an offset does not follow
  daylight-saving changes.
- A local time **skipped** by a clock change (02:30 on the night Madrid moves
  to summer time) is refused with the next valid time in the message.
- A local time that **happens twice** (02:30 on the night clocks go back) is
  refused with both offsets; pick a time outside the change.
- The database stores instants (`starts_at`, `ends_at`, `timestamptz`) and the
  zone. Responses return both UTC (`startsAt`, `endsAt`) and the local wall
  clock in the stored zone (`localStart`, `localEnd`).
- The duration is real elapsed time: a 60-minute interview at 01:30 on the
  spring-forward night ends at 03:30 local.

The rules live in `InterviewTimes` (no I/O, unit tested in `InterviewTimesTest`).

## Rules

| Field | Rule (422 `validation_failed` with `fields`) |
|---|---|
| `title` | 1–120 characters |
| `format` | `video`, `phone` or `onsite`; on-site needs a `location` |
| `location` | optional, ≤ 300 characters (room or meeting link) |
| `startsAt` | `yyyy-MM-ddTHH:mm`, whole minutes, in the future, at most 365 days ahead |
| `durationMinutes` | 15–480 |
| `interviewerIds` | 1–5 distinct members of the organization |

An interview can only be scheduled while the application is in `screening`,
`interview` or `offer` — otherwise **409 `application_not_schedulable`**.

## Conflicts

Before an interview is stored, the API looks for **scheduled** interviews in
the same organization that overlap the requested slot:

- **`interviewer_busy`** — one of the chosen interviewers is already in an
  interview at that time (one entry per interviewer and interview);
- **`candidate_busy`** — the candidate already has an interview at that time,
  for this application or another application of the same applicant.

Slots are half-open (`[start, end)`): an interview ending at 10:00 and one
starting at 10:00 do not clash. Cancelled interviews never block a slot.
Interviews in other organizations are not considered, even when a person is a
member of both.

A clash is refused with **409 `scheduling_conflict`** and the full list, local
times on the clock of the time zone used in the request:

```json
{
  "code": "scheduling_conflict",
  "message": "The interview overlaps 1 scheduled interview(s) of the same people. …",
  "conflicts": [
    {
      "reason": "interviewer_busy",
      "person": { "id": "…", "displayName": "Indy Interviewer" },
      "interviewId": "…",
      "startsAt": "2027-02-10T08:00:00Z",
      "endsAt": "2027-02-10T09:00:00Z",
      "localStart": "2027-02-10T03:00:00",
      "localEnd": "2027-02-10T04:00:00"
    }
  ]
}
```

Only the other interview's ID and times are returned — not its candidate,
title or location. Interviewer clashes come first (by name, then time), then
the candidate's.

**Concurrency.** Two recruiters booking the same person at the same moment
cannot both succeed: after validation the request takes a PostgreSQL
transaction-scoped advisory lock for every interviewer and for the applicant
(`SchedulingLocks`, keys in ascending order so requests never deadlock), then
checks for overlaps and inserts. A concurrent request for any of the same
people waits for the first to commit and then sees its interview.

**Tests.** `InterviewTimesTest` pins the clock-change edges to the minute
(Madrid, New York, Sydney, Lord Howe's 30-minute change, zones without daylight
saving). `InterviewControllerTest` checks that clashes are found on instants,
not wall clocks: zones that change clocks on different dates, an interview
running across the autumn change, half- and quarter-hour offsets, one-minute
overlaps, back-to-back slots and the order of multiple clashes.

## Web app

`/pipeline/applications/{aid}/interviews` (link "Interviews" on every pipeline
card; `candidates:view`) lists the application's interviews in their own time
zones. Recruiters and admins also get:

- a scheduling form — date, start time and duration on the wall clock of a
  chosen IANA zone (the browser's zone is preselected), format, location and
  1–5 interviewers from the members list; field rules are checked before
  sending and server 422 messages (for example a time skipped by a clock
  change) appear under the start time;
- the list of clashes from a 409, one sentence per clash, in the zone that was
  requested;
- a cancel button per scheduled interview that asks for a reason; a stale
  version reloads the list.

The form is only offered while the application is in screening, interview or
offer. Hiring managers see the list read-only.

## Routes

| Route | Who | Notes |
|---|---|---|
| `POST /v1/organizations/{id}/applications/{aid}/interviews` | `candidates:manage` | 201 with the interview |
| `GET /v1/organizations/{id}/applications/{aid}/interviews` | `candidates:view` | all, cancelled included, earliest first |
| `GET /v1/organizations/{id}/interviews/mine[?recentDays=]` | `interviews:view-assigned` | caller's scheduled interviews that have not ended, earliest first (≤ 200); `recentDays` (0–30, default 0) also includes those that ended in the last N days, so interviewers can reach them to write feedback (else 400 `invalid_parameter`) |
| `GET /v1/organizations/{id}/interviews/{iid}` | `candidates:view`, or an assigned interviewer | anyone else gets the same 404 as an unknown interview |
| `POST /v1/organizations/{id}/interviews/{iid}/cancel` | `candidates:manage` | `{reason, version}`; 409 `stale_version` / `interview_not_scheduled` |

Responses name the candidate (`candidate.fullName`) and the job title but never
include the applicant's email or phone. Logs carry IDs only — no names, titles,
locations or cancellation reasons.

## Data (Flyway V7)

- `interviews`: same-organization FK to the application, format/status CHECKs,
  15 minutes ≤ duration ≤ 8 hours, on-site needs a location, a cancelled
  interview records reason, actor and time (and a scheduled one has none),
  optimistic `version`.
- `interview_interviewers`: one row per interviewer with the organization ID;
  FKs to `interviews (organization_id, id)` and to
  `memberships (organization_id, user_id)`, so an interviewer is always a
  member of the interview's organization.
