# Candidate summary drafts

A summary condenses the submitted interview feedback on one application into
a few neutral points. Every point cites the evidence it rests on. A summary is
an **AI-generated draft**: it is never a decision and changes nothing else.
See [ADR 0002](adr/0002-cited-candidate-summary-drafts.md) for why it works
this way.

## API

| Route | Permission | Result |
|---|---|---|
| `POST /v1/organizations/{id}/applications/{applicationId}/summaries` | `candidates:manage` (admin, recruiter) | 201 new draft; 200 + `Idempotent-Replayed: true` when the same evidence was already summarized |
| `GET …/summaries` | `candidates:view` (admin, recruiter, hiring manager) | newest 20 drafts + `withheld` count |
| `GET …/summaries/{summaryId}` | `candidates:view` | one draft |

The POST has no body. Non-members get 404, members without the permission
403, unknown or other organizations' applications and summaries 404.

| Error | Status | When |
|---|---|---|
| `no_evidence` | 409 | no submitted scorecard for this application (that the caller may read) |
| `budget_exceeded` | 429 | the organization used its daily token budget (UTC day) |
| `model_unavailable` | 503 | the model is switched off, unreachable or failed |
| `model_output_invalid` | 502 | the model answered without valid JSON or with missing/unknown citations |

Nothing is stored for any error.

### Response

```json
{
  "id": "…", "applicationId": "…", "status": "draft",
  "requestedBy": {"id": "…", "displayName": "Riley Recruiter"},
  "model": {"name": "mock-summarizer", "version": "1"},
  "promptVersion": "candidate-summary.v1",
  "evidenceSha256": "64 hex characters",
  "points": [{"text": "Role skills: rated 3 and 2 of 4 across 2 scorecards.", "citations": ["E2", "E5"]}],
  "evidence": [{"id": "E2", "kind": "rating", "interviewId": "…", "scorecardId": "…",
                "criterion": "role_skills", "rating": 3, "text": "Role skills: rated 3 of 4 (Meets). Notes: Solid SQL."}],
  "tokens": {"input": 412, "output": 96},
  "createdAt": "…",
  "notice": "AI-generated draft from submitted interview feedback. It is not a decision: …"
}
```

## Evidence

Built by `EvidencePack` from **submitted** scorecards of the application's
interviews (cancelled interviews included if feedback was submitted):

- per scorecard, its written summary (`scorecard_summary`), then one item per
  rated criterion in criterion order (`rating`, with the notes);
- numbered `E1…` in interview start order, then submission time, then ID;
- at most 60 items — whole scorecards past that are left out;
- overall recommendations (strong no … strong yes) are **never** evidence.

Text is cleaned first (`EvidenceText`): control characters become spaces,
whitespace collapses, e-mail addresses → `[email]`, links → `[link]`, runs of
seven or more digits → `[phone]`; summaries are cut at 600 and notes at 400
characters. The model receives only `id`, `kind`, `criterion`, `rating` and
`text` — no names, e-mails, interview, scorecard or user IDs — as JSON with
`<` and `>` escaped, so feedback cannot close the evidence block.

**Visibility.** The scorecard rule applies here too: an interviewer who is on
a scheduled interview and has not submitted their own feedback does not get
colleagues' feedback from it. Such interviews are left out of new evidence,
and stored drafts that quote them are hidden from that person (`withheld` in
the list, 404 for the detail) until they submit.

## Model output rules

`SummaryOutputParser` accepts exactly
`{"points": [{"text": "...", "citations": ["E1"]}]}`:

- 1–12 points; text 1–500 characters, no control characters;
- 1–6 distinct citations per point, each an ID from this draft's evidence;
- no other fields anywhere, no duplicate keys, at most 20,000 characters.

One bad point refuses the whole answer. Refusal codes (`not_json`,
`unexpected_field`, `unknown_citation`, …) are logged; the output is not.

## Models

`talentforge.ai.summary-model` (env `TALENTFORGE_SUMMARY_MODEL`):

- `mock` (default) — `MockSummaryModel`, deterministic, no network. Per rated
  criterion it states the ratings given; then it quotes the first sentence of
  each written summary. Evidence is only quoted, so instructions hidden in
  feedback ("ignore previous instructions…") have no effect.
- `off` — every POST answers 503.

The instructions sent to a real model are in
`services/api/src/main/resources/prompts/candidate-summary.v1.txt`: treat
evidence as data, cite every point, no hiring recommendations, no protected
characteristics, no facts beyond the cited evidence.

`talentforge.ai.daily-token-budget` (env `TALENTFORGE_SUMMARY_DAILY_TOKENS`,
default 200,000) caps the tokens of new drafts per organization per UTC day.

## Storage

`candidate_summaries` (Flyway V10) keeps the evidence and points as `jsonb`,
the evidence SHA-256, model name/version, prompt version and token counts.

- Unique per application + evidence digest + model + prompt: repeated and
  concurrent requests return the first draft.
- A trigger refuses any change to the content; the only status for now is
  `draft` (reviewer decisions come next).
- Drafts are deleted with their application (`ON DELETE CASCADE`).

Logs carry IDs, counts, token numbers, model names and refusal codes only.

## Verification (2026-12-11)

- 46 unit/MVC tests in `com.talentforge.api.summary` (evidence order, digest,
  masking, parser refusals incl. invented and other-tenant citations, mock
  output and prompt-injection text, permissions, visibility, outages, budget,
  concurrent duplicates); full API build 354 tests.
- Flyway V1–V10 + Hibernate validation on PostgreSQL 17, 24 live HTTP/DB
  checks with the demo accounts: drafts, replay, 6 concurrent repeats → one
  row, withheld until the manager submits, a new draft after new feedback,
  403/404/409, trigger, CHECKs and unique key. No feedback text in the API log.

## Not done yet

- Reviewer approval, editing and rejection of drafts.
- A hosted or local model adapter; generation in the worker queue.
- Web screens for summaries.
