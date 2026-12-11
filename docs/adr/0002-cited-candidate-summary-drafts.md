# 0002. Candidate summaries are cited drafts from submitted scorecards

- **Status:** Accepted
- **Date:** 2026-12-11

## Context

Recruiters want a short summary of the interview feedback on an application.
A language model can write one, but in hiring it must not become a hidden
decision maker: it must not invent facts, recommend outcomes, use protected
characteristics, see more than the requester may see, or leak feedback into
logs. The demo and CI must work without paid API keys.

ADR 0001 placed AI drafting in `services/worker`. The worker does not exist
yet, and with a deterministic mock a draft takes milliseconds.

## Decision

1. **Facts first, with ordinary code.** The evidence is built from submitted
   scorecards only: each interviewer's written summary and each criterion
   rating with its notes, numbered `E1`, `E2`, ... in interview and submission
   order. Overall recommendations (yes/no) are never evidence. Draft
   scorecards and feedback the requester may not read yet are left out.
2. **Minimal, cleaned context.** Evidence text has control characters removed,
   e-mail addresses, links and phone numbers masked, and a length limit. The
   model gets the versioned instructions (`candidate-summary.v1`) and the
   evidence as escaped JSON — no names, e-mails or internal IDs.
3. **Replaceable adapter.** `SummaryModel` hides the provider.
   `MockSummaryModel` is deterministic and is the default
   (`talentforge.ai.summary-model=mock`); `off` turns the feature off (503).
   A hosted adapter can be added later without touching the rules below.
4. **Strict output.** The answer must be JSON with only `points`, 1-12 points,
   each with only `text` and 1-6 citations of existing evidence IDs. Anything
   else is refused as a whole (502) and nothing is stored; only refusal codes
   are logged.
5. **Drafts only.** A valid answer is stored as an immutable `draft` with the
   evidence it saw, its SHA-256, the model name/version, the prompt version and
   token counts. It changes no application, stage or scorecard. The same
   evidence with the same model and prompt returns the stored draft.
6. **Budget.** Each organization has a daily token budget (UTC day); past it,
   new drafts get 429 while existing drafts can still be fetched.
7. **Inline for now.** Drafts are generated in the API request, outside any
   database transaction. Moving the call to the worker queue is a later step
   once a real, slower model is plugged in.

## Consequences

- A reviewer can check every sentence against its cited evidence, which is
  stored with the draft and cannot change.
- Repeated or concurrent requests are cheap and safe (unique key on
  application + evidence digest + model + prompt).
- Feedback text is stored a second time inside drafts, so retention and
  deletion must cover `candidate_summaries` (they cascade with the
  application).
- Reviewer approval (added 2026-12-11, Flyway V11): someone with
  `summaries:review` other than the requester approves a draft once, as is
  or with reworded points that still cite only its own evidence, or rejects
  it with a reason. The decision is final and stored beside the unchanged
  model output; a draft whose evidence changed since it was made cannot be
  reviewed (409 `summary_outdated`). Details in `docs/ai-summaries.md`.
