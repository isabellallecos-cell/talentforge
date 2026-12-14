#!/usr/bin/env python3
"""Walk through the TalentForge demo workflow against a running API.

Uses only the Python standard library and the public HTTP API, with the demo
accounts that the API creates under the ``demo`` profile (see docs/demo.md):

 1. a recruiter drafts a requisition and submits it; the hiring manager approves it
 2. the recruiter publishes it on the careers site
 3. a fictional applicant applies without an account
 4. the recruiter moves the application to screening, then to interview
 5. the recruiter schedules an interview for the next whole minute
 6. the interviewer fills in and submits a scorecard once it has started
 7. the recruiter requests an AI summary draft (mock model) that cites the feedback
 8. the hiring manager approves the draft; it stays advice, not a decision
 9. the hiring manager makes the decision: the application moves to offer
10. the stage history and the funnel report show what happened

Every run uses a new requisition and applicant, so the script can run again
on the same database. Passwords are read from TALENTFORGE_DEMO_PASSWORD and
never printed. Exit code 0 when every check passed, 1 when one failed and 2
when the API could not be used at all.
"""

from __future__ import annotations

import argparse
import http.cookiejar
import json
import os
import sys
import time
import urllib.error
import urllib.request
import uuid
from datetime import UTC, datetime, timedelta
from zoneinfo import ZoneInfo

ORG_SLUG = "northwind-talent"
ACCOUNTS = {
    "admin": "admin@northwind.example.org",
    "recruiter": "recruiter@northwind.example.org",
    "manager": "manager@northwind.example.org",
    "interviewer": "interviewer@northwind.example.org",
}
INTERVIEW_ZONE = "Europe/Madrid"


class DemoError(Exception):
    """The API answered in a way that makes the rest of the walkthrough pointless."""


class Client:
    """One browser-like session: its own cookies, the CSRF header on every write."""

    def __init__(self, base_url: str) -> None:
        self.base_url = base_url.rstrip("/")
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        self.refresh_csrf()

    def refresh_csrf(self) -> None:
        self.request("GET", "/v1/auth/csrf")

    def _csrf_token(self) -> str | None:
        return next((c.value for c in self.jar if c.name == "XSRF-TOKEN"), None)

    def request(self, method: str, path: str, body: object | None = None) -> tuple[int, object, dict]:
        headers = {"Accept": "application/json"}
        data = None
        if body is not None:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
        token = self._csrf_token()
        if method != "GET" and token:
            headers["X-XSRF-TOKEN"] = token
        req = urllib.request.Request(self.base_url + path, data=data, headers=headers, method=method)
        try:
            with self.opener.open(req, timeout=30) as resp:
                return resp.status, _json(resp.read()), dict(resp.headers)
        except urllib.error.HTTPError as err:
            return err.code, _json(err.read()), dict(err.headers)

    def sign_in(self, email: str, password: str) -> dict:
        status, body, _ = self.request("POST", "/v1/auth/login", {"email": email, "password": password})
        if status != 200:
            raise DemoError(f"sign-in failed for {email} (HTTP {status}); is the API running with the demo "
                            "profile and the same TALENTFORGE_DEMO_PASSWORD?")
        # The session and the CSRF token change at sign-in.
        self.refresh_csrf()
        return body


def _json(raw: bytes) -> object:
    if not raw:
        return None
    try:
        return json.loads(raw)
    except ValueError:
        return None


class Walkthrough:
    def __init__(self, base_url: str, password: str, wait_limit: int) -> None:
        self.base_url = base_url
        self.password = password
        self.wait_limit = wait_limit
        self.passed = 0
        self.failed = 0

    def check(self, label: str, condition: bool, detail: str = "") -> None:
        if condition:
            self.passed += 1
            print(f"  ok    {label}")
        else:
            self.failed += 1
            print(f"  FAIL  {label}" + (f" ({detail})" if detail else ""))

    def expect(self, label: str, result: tuple[int, object, dict], status: int) -> dict:
        code, body, _ = result
        self.check(label, code == status, f"HTTP {code}: {_short(body)}")
        if code != status:
            raise DemoError(f"stopped after: {label}")
        return body if isinstance(body, dict) else {"items": body}

    @staticmethod
    def schedule(client: Client, app_path: str, starts: datetime, interviewer_id: str) -> tuple[int, object, dict]:
        return client.request("POST", f"{app_path}/interviews", {
            "title": "Technical interview",
            "format": "video",
            "location": "Video call (link sent separately)",
            "startsAt": starts.replace(tzinfo=None).isoformat(),
            "timeZone": INTERVIEW_ZONE,
            "durationMinutes": 15,
            "interviewerIds": [interviewer_id],
        })

    def run(self) -> None:
        run_id = datetime.now(UTC).strftime("%Y%m%d-%H%M%S") + "-" + uuid.uuid4().hex[:4]
        print(f"TalentForge demo run {run_id} against {self.base_url}")

        sessions = {}
        for role, email in ACCOUNTS.items():
            client = Client(self.base_url)
            sessions[role] = (client, client.sign_in(email, self.password))
        recruiter, recruiter_me = sessions["recruiter"]
        manager, manager_me = sessions["manager"]
        interviewer, interviewer_me = sessions["interviewer"]
        admin, _ = sessions["admin"]
        org = next((m["organizationId"] for m in recruiter_me["memberships"]), None)
        if org is None:
            raise DemoError("the recruiter demo account has no organization")
        base = f"/v1/organizations/{org}"
        print("\n1. Requisition approval")
        self.check("four demo accounts signed in", True)

        draft = self.expect("recruiter drafts a requisition", recruiter.request("POST", f"{base}/requisitions", {
            "title": f"Data Engineer (demo {run_id})",
            "department": "Data",
            "location": "Remote (EU)",
            "employmentType": "full_time",
            "headcount": 1,
            "salaryMin": 52000,
            "salaryMax": 64000,
            "salaryCurrency": "EUR",
            "description": "Synthetic opening created by scripts/demo.py.",
            "hiringManagerId": manager_me["id"],
        }), 201)
        req_id = draft["id"]
        submitted = self.expect("recruiter submits it for approval", recruiter.request(
            "POST", f"{base}/requisitions/{req_id}/submit", {"version": draft["version"]}), 200)
        code, body, _ = recruiter.request("POST", f"{base}/requisitions/{req_id}/approve",
                                          {"version": submitted["version"]})
        self.check("the submitter cannot approve their own request", code == 403, f"HTTP {code}")
        approved = self.expect("hiring manager approves it", manager.request(
            "POST", f"{base}/requisitions/{req_id}/approve",
            {"version": submitted["version"], "note": "Budget confirmed."}), 200)
        self.check("requisition is approved", approved.get("status") == "approved", str(approved.get("status")))

        print("\n2. Careers site")
        posting = self.expect("recruiter publishes the job", recruiter.request(
            "POST", f"{base}/jobs", {"requisitionId": req_id}), 201)
        posting_id = posting["id"]
        visitor = Client(self.base_url)
        public = self.expect("the job is on the public careers page", visitor.request(
            "GET", f"/v1/public/organizations/{ORG_SLUG}/jobs/{posting_id}"), 200)
        self.check("public job shows no internal fields",
                   not any(k in public for k in ("hiringManager", "requisitionId", "version", "publishedBy")))

        print("\n3. Application")
        applicant = {
            "fullName": "Jordan Example",
            "email": f"jordan.{run_id}@applicants.example.org",
            "phone": "+34 600 000 000",
            "coverLetter": "Fictional applicant created by the demo script.",
            "privacyConsent": True,
        }
        apply_path = f"/v1/public/organizations/{ORG_SLUG}/jobs/{posting_id}/applications"
        receipt = self.expect("a fictional applicant applies", visitor.request("POST", apply_path, applicant), 202)
        repeat = self.expect("applying again gives the same receipt", visitor.request(
            "POST", apply_path, applicant), 202)
        self.check("receipts are identical", receipt == repeat)

        print("\n4. Pipeline")
        board = self.expect("recruiter opens the pipeline board", recruiter.request(
            "GET", f"{base}/jobs/{posting_id}/applications"), 200)
        cards = board.get("applications", [])
        self.check("one application on the board", len(cards) == 1, f"{len(cards)} cards")
        card = cards[0]
        app_path = f"{base}/applications/{card['id']}"
        moved = self.expect("recruiter moves it to screening", recruiter.request(
            "POST", f"{app_path}/stage", {"stage": "screening", "version": card["version"]}), 200)
        code, body, _ = recruiter.request("POST", f"{app_path}/stage",
                                          {"stage": "interview", "version": card["version"]})
        self.check("a stale version is refused", code == 409 and _code(body) == "stale_version",
                   f"HTTP {code} {_code(body)}")
        moved = self.expect("recruiter moves it to interview", recruiter.request(
            "POST", f"{app_path}/stage", {"stage": "interview", "version": moved["version"]}), 200)

        print("\n5. Interview")
        zone = ZoneInfo(INTERVIEW_ZONE)
        # Start times are whole minutes: take the next one at least 10 seconds away. An
        # earlier run's interview may still occupy the demo interviewer; then start
        # when it ends, as long as that is within --wait-limit.
        starts = (datetime.now(zone) + timedelta(seconds=70)).replace(second=0, microsecond=0)
        result = self.schedule(recruiter, app_path, starts, interviewer_me["id"])
        if result[0] == 409 and _code(result[1]) == "scheduling_conflict":
            busy_until = max(datetime.fromisoformat(c["endsAt"]) for c in result[1].get("conflicts", []))
            starts = max(starts, busy_until.astimezone(zone))
            if (starts - datetime.now(zone)).total_seconds() > self.wait_limit:
                raise DemoError(f"the demo interviewer is booked by an earlier run until "
                                f"{busy_until.astimezone(UTC):%H:%M} UTC; run again after that")
            result = self.schedule(recruiter, app_path, starts, interviewer_me["id"])
        interview = self.expect("recruiter schedules an interview", result, 201)
        interview_id = interview["id"]
        code, body, _ = recruiter.request("POST", f"{app_path}/interviews", {
            "title": "Double booking",
            "format": "phone",
            "startsAt": (starts + timedelta(minutes=5)).replace(tzinfo=None).isoformat(),
            "timeZone": INTERVIEW_ZONE,
            "durationMinutes": 30,
            "interviewerIds": [interviewer_me["id"]],
        })
        self.check("an overlapping booking is refused", code == 409 and _code(body) == "scheduling_conflict",
                   f"HTTP {code} {_code(body)}")

        print("\n6. Scorecard")
        card_path = f"{base}/interviews/{interview_id}/scorecards/mine"
        scorecard = self.expect("interviewer saves a draft scorecard", interviewer.request("PUT", card_path, {
            "version": None,
            "recommendation": "yes",
            "summary": "Walked through a batch pipeline design and explained the trade-offs clearly.",
            "ratings": [
                {"criterion": "role_skills", "rating": 3, "notes": "Solid SQL and data modelling."},
                {"criterion": "problem_solving", "rating": 4, "notes": "Broke the outage scenario into steps."},
                {"criterion": "communication", "rating": 3, "notes": None},
                {"criterion": "collaboration", "rating": 3, "notes": "Asked how the team reviews changes."},
            ],
        }), 200)
        wait = (starts - datetime.now(zone)).total_seconds() + 1
        if wait > self.wait_limit:
            raise DemoError(f"the interview starts in {wait:.0f} s, more than --wait-limit")
        if wait > 0:
            print(f"  ...   waiting {wait:.0f} s for the interview to start")
            time.sleep(wait)
        self.expect("interviewer submits it after the start", interviewer.request(
            "POST", f"{card_path}/submit", {"version": scorecard["version"]}), 200)
        feedback = self.expect("recruiter reads the submitted feedback", recruiter.request(
            "GET", f"{app_path}/scorecards"), 200)
        self.check("one submitted scorecard", len(feedback.get("scorecards", [])) == 1)

        print("\n7. AI summary draft")
        summary_path = f"{app_path}/summaries"
        draft_summary = self.expect("recruiter requests a summary draft", recruiter.request(
            "POST", summary_path), 201)
        evidence_ids = {item["id"] for item in draft_summary.get("evidence", [])}
        self.check("draft is labelled as an AI draft", draft_summary.get("status") == "draft"
                   and "not a decision" in (draft_summary.get("notice") or ""))
        self.check("every point cites submitted feedback", bool(draft_summary.get("points")) and all(
            p["citations"] and set(p["citations"]) <= evidence_ids for p in draft_summary["points"]))
        self.check("recommendations are not evidence",
                   all(item["kind"] != "recommendation" for item in draft_summary.get("evidence", [])))
        _, again, headers = recruiter.request("POST", summary_path)
        self.check("asking again reuses the same draft", isinstance(again, dict)
                   and again.get("id") == draft_summary["id"] and headers.get("Idempotent-Replayed") == "true")

        print("\n8. Summary review")
        review_path = f"{summary_path}/{draft_summary['id']}/review"
        code, body, _ = recruiter.request("POST", review_path, {"decision": "approve"})
        self.check("the requester cannot review their own draft", code == 403, f"HTTP {code}")
        reviewed = self.expect("hiring manager approves the draft as is", manager.request(
            "POST", review_path, {"decision": "approve"}), 200)
        self.check("summary is approved and still not a decision", reviewed.get("status") == "approved"
                   and "not a hiring decision" in (reviewed.get("notice") or ""))
        _, still, _ = manager.request("GET", app_path)
        self.check("the summary did not move the application",
                   isinstance(still, dict) and still.get("stage") == "interview")

        print("\n9. Decision")
        offer = self.expect("hiring team moves the application to offer", recruiter.request(
            "POST", f"{app_path}/stage", {"stage": "offer", "version": moved["version"],
                                          "reason": "Panel feedback and reviewed summary support an offer."}), 200)
        self.check("application is at offer", offer.get("stage") == "offer")

        print("\n10. History and reports")
        history = self.expect("stage history", recruiter.request("GET", f"{app_path}/stage-transitions"), 200)
        rows = history.get("items", history.get("transitions", []))
        stages = [row.get("toStage", row.get("to")) for row in rows]
        self.check("history has every move with its actor", stages[-3:] == ["screening", "interview", "offer"]
                   and all(row.get("actor") for row in rows[-3:]), str(stages))
        events = self.expect("requisition events", recruiter.request(
            "GET", f"{base}/requisitions/{req_id}/events"), 200)
        actions = [e.get("action") for e in events.get("items", [])]
        self.check("requisition history: create, submit, approve", actions[:3] == ["create", "submit", "approve"],
                   str(actions))
        today = datetime.now(UTC).date().isoformat()
        funnel = self.expect("funnel report for today", admin.request(
            "GET", f"{base}/reports/funnel?from={today}&to={today}&postingId={posting_id}"), 200)
        self.check("funnel counts the application at offer", funnel.get("applications") == 1
                   and (funnel.get("currentStages") or {}).get("offer") == 1, _short(funnel.get("currentStages")))

        print(f"\nOpen the web app as recruiter@northwind.example.org and look for "
              f"'Data Engineer (demo {run_id})'.")


def _code(body: object) -> str | None:
    return body.get("code") if isinstance(body, dict) else None


def _short(body: object) -> str:
    text = json.dumps(body) if body is not None else "no body"
    return text if len(text) <= 300 else text[:297] + "..."


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--api", default=os.environ.get("TALENTFORGE_API_URL", "http://localhost:8080"),
                        help="API base URL (default: $TALENTFORGE_API_URL or http://localhost:8080)")
    parser.add_argument("--wait-limit", type=int, default=90,
                        help="most seconds to wait for the demo interview to start (default: 90)")
    args = parser.parse_args(argv)
    password = os.environ.get("TALENTFORGE_DEMO_PASSWORD", "")
    if not password:
        print("Set TALENTFORGE_DEMO_PASSWORD to the password the API seeded the demo accounts with.",
              file=sys.stderr)
        return 2
    walkthrough = Walkthrough(args.api, password, args.wait_limit)
    try:
        walkthrough.run()
    except DemoError as err:
        print(f"\nDemo stopped: {err}", file=sys.stderr)
        print(f"{walkthrough.passed} passed, {walkthrough.failed} failed")
        return 2 if walkthrough.passed == 0 else 1
    except urllib.error.URLError as err:
        print(f"\nCannot reach the API at {args.api}: {err.reason}", file=sys.stderr)
        return 2
    print(f"\n{walkthrough.passed} passed, {walkthrough.failed} failed")
    return 0 if walkthrough.failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
