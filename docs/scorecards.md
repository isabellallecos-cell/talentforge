# Scorecards

Every interviewer assigned to an interview gives structured feedback on it:
the same four criteria for every candidate, a rating for each, an overall
recommendation and a written summary. Asking the same questions of everyone
keeps feedback comparable and easier to review for bias.

## Template

`GET /v1/scorecard-template` returns the lists below, so the web app does not
have to repeat them.

| Criterion | Key | What the interviewer looks for |
|---|---|---|
| Role skills | `role_skills` | Shows the skills the job needs, with concrete examples. |
| Problem solving | `problem_solving` | Breaks a problem down, weighs options and explains trade-offs. |
| Communication | `communication` | Explains ideas clearly and checks they were understood. |
| Collaboration | `collaboration` | Works with others, gives and takes feedback, shares credit. |

Ratings: `1` does not meet, `2` partly meets, `3` meets, `4` exceeds. There is
no neutral middle, and the recommendation (`strong_no`, `no`, `yes`,
`strong_yes`) has no "unsure": the interviewer has to lean one way.

## Writing feedback

| Endpoint | What it does |
|---|---|
| `GET …/interviews/{iid}/scorecards/mine` | The caller's scorecard, or `status: "not_started"` with no `id`/`version` |
| `PUT …/interviews/{iid}/scorecards/mine` | Saves a draft: `{version, recommendation?, summary?, ratings: [{criterion, rating, notes?}]}` |
| `POST …/interviews/{iid}/scorecards/mine/submit` | Submits the stored draft: `{version}` |

Rules:

- Only people with `scorecards:submit` (admin, hiring manager, interviewer)
  who are **assigned to the interview** write its scorecard. Recruiters get
  403; members who are not on the panel get 404, the same as an unknown
  interview.
- One scorecard per interviewer and interview (unique in the database). The
  first save sends `version: null`; later saves send the version they loaded.
  Another tab's save, or two first saves at once, give 409 `stale_version`.
  Saving the same content again changes nothing and keeps the version.
- A draft may be partial. `missing` lists what still blocks submitting, in
  order: unrated criteria (`ratings.<key>`), `recommendation`, `summary`.
- Submitting needs every criterion rated, a recommendation and a summary
  (422 with those field names otherwise) and an interview that has started
  (409 `interview_not_started`; drafts can be written beforehand).
- A submitted scorecard is final: further saves or submits give 409
  `scorecard_submitted`. The database enforces this too (trigger on
  `scorecards` and `scorecard_ratings`).
- A cancelled interview takes no feedback (409 `interview_cancelled`);
  scorecards submitted before the cancellation stay.
- Blank notes and summaries are stored as empty (null). Logs carry IDs and
  counts only, never feedback text or names.

## Reading feedback

`GET /v1/organizations/{id}/applications/{aid}/scorecards` (`candidates:view`)
returns, for one application:

- `interviews`: each interview with `expected` (assigned interviewers, or the
  number submitted for a cancelled interview), `submitted` and
  `withheldFromMe`;
- `scorecards`: the submitted scorecards the caller may see, oldest first;
- `recommendations`: counts per recommendation over those scorecards;
- `withheld`: submitted scorecards hidden from the caller.

Drafts are never shown to anyone but their author. A hiring manager who sits
on a panel does not see colleagues' scorecards for that interview until they
have submitted their own, so every interviewer forms an independent opinion
before reading anyone else's.

## Schema

Migration `V8__scorecards.sql`:

- `scorecards`: organization, interview, author, status `draft`/`submitted`,
  recommendation, summary (≤4,000 characters), `submitted_at`, `version`.
  Composite foreign keys tie it to an interview of the same organization and
  to an assigned interviewer (`interview_interviewers`); a CHECK requires a
  recommendation, summary and submission time once submitted.
- `scorecard_ratings`: one row per criterion (`rating` 1–4, `notes` ≤2,000).
- Deleting an interview (for retention) removes its scorecards and ratings.
- Rollback: forward-only; a later migration would drop both tables and the two
  guard functions.

## Web app

- **My interviews** (`/interviews`, `interviews:view-assigned`) lists the
  member's upcoming interviews and those that ended in the last 14 days
  (`interviews/mine?recentDays=14`), each with a **Feedback** link for members
  with `scorecards:submit`.
- Panel members also find **Your feedback** on an application's interviews
  page.
- **Interview feedback** (`/interviews/:interviewId/feedback`) shows each
  criterion with its description, a 1–4 choice and optional notes, then the
  recommendation and summary (character count shown). The page mirrors the
  server's rules: length limits on every save; all ratings, a recommendation
  and a summary before submitting. *Save draft* sends nothing when nothing
  changed. *Submit…* asks for confirmation, saves pending changes first, then
  submits; the page then shows the scorecard read-only.
- If another tab saved in the meantime (409 `stale_version`) the page says so,
  disables saving and offers *Reload scorecard* instead of overwriting.
  `scorecard_submitted` and `interview_cancelled` reload the page;
  `interview_not_started` keeps the saved draft and says when submitting
  becomes possible.
