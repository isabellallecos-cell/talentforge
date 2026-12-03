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
Overlap checks between interviews come with conflict detection.

## Routes

| Route | Who | Notes |
|---|---|---|
| `POST /v1/organizations/{id}/applications/{aid}/interviews` | `candidates:manage` | 201 with the interview |
| `GET /v1/organizations/{id}/applications/{aid}/interviews` | `candidates:view` | all, cancelled included, earliest first |
| `GET /v1/organizations/{id}/interviews/mine` | `interviews:view-assigned` | caller's scheduled interviews that have not ended, earliest first (≤ 200) |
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
