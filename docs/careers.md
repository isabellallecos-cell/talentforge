# Careers site and applications

Approved requisitions are published as **job postings** on a public careers
site. Anyone can read open postings and apply without an account. The demo only
uses synthetic jobs and fictional applicants; the site says so on every page.

```text
job_requisitions (approved) ──publish──▶ job_postings (open) ──close──▶ closed
applicants (one per organization + email) ──apply──▶ applications (submitted)
applications ──0..1──▶ application_documents (resume)
```

## Data (Flyway V4)

| Table | Notes |
|---|---|
| `job_postings` | One per requisition (`UNIQUE (requisition_id)`), same-organization FK to the requisition. Title, department, location, type, salary and description are **copied at publish time**, so later requisition edits do not change what applicants saw. `status` is `open` or `closed`; a closed posting must record who closed it and when. Optimistic `version`. |
| `applicants` | Per organization: `UNIQUE (organization_id, email)`, email stored lower-cased and trimmed (CHECK). The same person applying to two organizations is two unrelated rows. |
| `applications` | `UNIQUE (job_posting_id, applicant_id)`; composite FKs keep the posting and the applicant in the application's organization. `status` is only `submitted` until the stage state machine arrives; `consented_at` is required. |

Flyway V5 adds `application_documents`:

| Table | Notes |
|---|---|
| `application_documents` | One resume per application (`UNIQUE (application_id, kind)`), composite FK to the application in the same organization (`ON DELETE CASCADE`). The file is stored as `bytea` with `file_name`, the **detected** `content_type`, `size_bytes` (1 byte – 5 MiB, CHECK = `octet_length(content)`) and `sha256` (lower-case hex, CHECK). Rows are never updated, only deleted. |

Deleting an organization or requisition cascades to its postings and
applications. Rollback is a new forward migration (see the file header).

## API

Recruiter side (signed in, see [role-permissions.md](security/role-permissions.md)):

| Endpoint | Needs | Result |
|---|---|---|
| `GET /v1/organizations/{id}/jobs[?requisitionId=]` | `requisitions:view` | Postings with `applicationCount` and `publicPath` |
| `POST /v1/organizations/{id}/jobs` `{requisitionId}` | `jobs:publish` | 201; 409 `requisition_not_approved` or `already_published` |
| `POST /v1/organizations/{id}/jobs/{jobId}/close` `{version}` | `jobs:publish` | 200; 409 `stale_version` or `posting_closed` |
| `GET /v1/organizations/{id}/applications/{appId}/documents` | `candidates:view` | Metadata only: `id`, `kind`, `fileName`, `contentType`, `sizeBytes`, `sha256`, `uploadedAt` |
| `GET …/documents/{docId}/content` | `candidates:view` | The file as an attachment |
| `DELETE …/documents/{docId}` | `candidates:manage` | 204; the bytes are gone from the database |

Public side (no session):

| Endpoint | Result |
|---|---|
| `GET /v1/public/organizations/{slug}/jobs` | The organization and its open postings, newest first |
| `GET /v1/public/organizations/{slug}/jobs/{jobId}` | One open posting |
| `POST /v1/public/organizations/{slug}/jobs/{jobId}/applications` | 202 `{status: "received", jobTitle, organizationName}` |

Public responses never include headcount, the hiring manager, the requisition
ID or who published the posting. An unknown organization, an unknown posting, a
posting of another organization and a closed posting all answer the same 404.

Only those three routes are open. Any other method on them (`PUT`, `PATCH`,
`DELETE`, `POST` on the job list, `GET` on `…/applications`), any deeper path
under `/v1/public/organizations/{slug}` and every recruiter route above answer
401 `unauthenticated` without a session; a write without the CSRF token answers
403 first. Paths with `..`, encoded slashes or `;` parameters are refused with
400 by Spring Security's firewall. `PublicAccessRulesTest` checks each case and
that no service is called.

### Applying

Body: `fullName` (≤120, no control characters), `email` (≤254), optional
`phone` (≤40, digits and `+ ( ) - .`), optional `coverLetter` (≤4000) and
`privacyConsent`, which must be `true`. Problems come back as 422
`validation_failed` with every field listed. Names may use any script;
line breaks are allowed in the cover letter only. The limits are tested at and
one past each boundary on both sides (`ApplicationRequestValidationTest`,
`application-form.spec.ts`).

- **Repeats are safe.** Applicant and application are written with
  `INSERT … ON CONFLICT DO NOTHING`, so retries and concurrent first
  submissions create one applicant and one application.
- **No overwrites, no enumeration.** A second submission with a known email
  does not change the stored applicant and gets the same 202 receipt as a
  first one, so the endpoint does not reveal who has applied.
- **Closing races.** The posting row is read with a shared lock while applying;
  a concurrent close waits, and an application that starts after the close
  gets 404.
- **CSRF** still applies: the web app fetches `GET /v1/auth/csrf` first.
- **Logs** carry posting, organization, applicant and application IDs only —
  never names, emails, phone numbers or cover letters.

### Resume upload

The same endpoint also accepts `multipart/form-data`: an `application` part
with the JSON body above (`Content-Type: application/json`) and an optional
`resume` file part. The web app always sends multipart.

| Rule | Answer |
|---|---|
| Extension `.pdf`, `.docx` or `.txt` (case-insensitive) | otherwise 422 `resume`: must be a .pdf, .docx or .txt file |
| The bytes match the extension: PDF header `%PDF-1.`/`%PDF-2.` and `%%EOF` in the last KiB; DOCX is a ZIP with `[Content_Types].xml` and `word/document.xml` (read from the central directory, nothing is decompressed); text is strict UTF-8 without control characters other than tab, CR, LF, FF | 422 `resume`: is not a valid PDF file / Word (.docx) document / UTF-8 plain text |
| No `vbaProject.bin` in a Word file | 422 `resume`: must not contain macros |
| 1 byte to 5 MiB | 422 `resume`: must not be empty / must be at most 5 MB |
| Request over the multipart limit (6 MB file, 7 MB request) | 413 `file_too_large`, before the body is read |
| A file name | last path segment, NFC, control characters removed, ≤ 255 characters |

- The browser's `Content-Type` for the file is ignored; the stored and served
  type is the detected one.
- The resume is checked **before** anything is stored, so a refused file
  refuses the whole application. An empty file part with no file name (an
  untouched file input) counts as no resume.
- A **repeated** application keeps the first application and discards the
  resume sent with the repeat, like the rest of the repeated form.
- Downloads are always `Content-Disposition: attachment` with
  `X-Content-Type-Options: nosniff`, `Content-Security-Policy: default-src
  'none'; sandbox` and `Cache-Control: no-store, private`, so an uploaded file
  is never rendered inside the app's origin.
- Another organization's or application's document, an unknown one and a
  deleted one all answer the same 404.
- Logs carry document, application, organization and user IDs, the type and
  the size — never the file name or contents.

## Web app

- `/careers/:slug` lists open jobs; `/careers/:slug/jobs/:jobId` shows one job
  and the application form, outside the signed-in shell. The form checks the
  API's rules first, maps a 422 back onto the fields, and replaces itself with
  a confirmation that receives focus. The optional **Resume** input checks
  the extension and size as soon as a file is chosen, shows the selected name
  and size, and maps a 422 (content check) or 413 back onto the field.
- On an approved requisition (`/requisitions/:id`) the **Careers site** panel
  shows whether it is published, links to the public page, shows the number of
  applications, and offers **Publish** / **Close posting** to `jobs:publish`.

## Verified

- 170 JUnit tests (`ResumeValidatorTest`, `ApplicationDocumentControllerTest`,
  `CareersControllerTest` incl. multipart, `JobPostingControllerTest`,
  `ApplicationRequestValidationTest`, `PublicAccessRulesTest`, plus the
  existing suites) and 78 web Vitest tests.
- Against PostgreSQL 17: Flyway V1–V5 and Hibernate validation; 30 HTTP and
  database checks for postings and applications (publish rules, anonymous
  listing, repeat and 8 concurrent applications → one row each, closed
  postings, constraints, organization cascade); 32 for resumes (PDF/DOCX/TXT
  accepted with the detected type and matching SHA-256, renamed executable,
  macro DOCX, SVG and 5 MiB + 1 refused with nothing stored, exactly 5 MiB
  accepted, 8 MiB → 413, repeat keeps the first resume, 8 concurrent applies
  → one application and one document, role checks, download headers, delete,
  document CHECK/unique/FK constraints, cascade from the application, no file
  names or emails in the log).
- 22 browser checks of the publish → apply → close flow, and 9 for the resume
  field (extension and size errors with focus, server 422 on the field,
  upload, applying without a resume).

## Not yet

- Rate limiting of anonymous applications, malware scanning of uploads, and
  the applicant-facing status page.
- Recruiters cannot list applications in the web app yet; document download
  and delete are API-only until the pipeline board links them.
