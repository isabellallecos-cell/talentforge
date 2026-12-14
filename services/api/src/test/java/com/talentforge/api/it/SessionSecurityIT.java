package com.talentforge.api.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.talentforge.api.it.ApiClient.Response;
import com.talentforge.api.it.TestOrganization.Member;
import com.talentforge.api.it.TestOrganization.Posting;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Sessions, CSRF and tenant isolation through the real filter chain, the real
 * session store and real rows: refused requests must also leave nothing behind.
 */
@EnabledIfEnvironmentVariable(named = PostgresIntegrationTest.DB_URL_VARIABLE, matches = ".+")
class SessionSecurityIT extends PostgresIntegrationTest {

    @Test
    void signInRotatesTheSessionAndTheCsrfToken() {
        TestOrganization org = newOrganization();
        Member first = org.member("recruiter");
        Member second = org.member("admin");
        ApiClient browser = signedIn(first.email());
        String firstSession = browser.sessionId().orElseThrow();
        String firstToken = browser.csrfToken();

        browser.signIn(second.email(), TestOrganization.PASSWORD);

        assertThat(browser.sessionId()).isPresent().get().isNotEqualTo(firstSession);
        assertThat(browser.csrfToken()).isNotEqualTo(firstToken);
        assertThat(browser.get("/v1/auth/me").body().path("email").asText()).isEqualTo(second.email());
        // The old session cookie no longer signs anyone in.
        assertThat(ApiClient.getWithCookie(port, "/v1/auth/me", ApiClient.SESSION_COOKIE + "=" + firstSession).status())
                .isEqualTo(401);
    }

    @Test
    void aTokenFromBeforeSignInIsRefused() {
        TestOrganization org = newOrganization();
        Member recruiter = org.member("recruiter");
        UUID application = org.application(org.openPosting(recruiter, org.member("hiring_manager")), "submitted");
        ApiClient browser = client();
        String preLoginToken = browser.refreshCsrf();
        Response login = browser.post("/v1/auth/login", ApiClient.JSON.createObjectNode()
                .put("email", recruiter.email()).put("password", TestOrganization.PASSWORD), preLoginToken);
        assertThat(login.status()).isEqualTo(200);

        Response move = browser.post(stagePath(org, application), nextStage(0), preLoginToken);

        assertThat(move.status()).isEqualTo(403);
        assertUnchanged(application);
    }

    @Test
    void signOutEndsTheSessionOnTheServer() {
        TestOrganization org = newOrganization();
        ApiClient browser = signedIn(org.member("recruiter").email());
        String session = browser.sessionId().orElseThrow();

        assertThat(browser.post("/v1/auth/logout", ApiClient.JSON.createObjectNode()).status()).isEqualTo(204);

        assertThat(ApiClient.getWithCookie(port, "/v1/auth/me", ApiClient.SESSION_COOKIE + "=" + session).status())
                .isEqualTo(401);
        assertThat(ApiClient.getWithCookie(port, "/v1/organizations/" + org.id + "/members",
                ApiClient.SESSION_COOKIE + "=" + session).status()).isEqualTo(401);
    }

    @Test
    void writesWithoutTheCsrfHeaderChangeNothing() {
        TestOrganization org = newOrganization();
        Member recruiter = org.member("recruiter");
        UUID application = org.application(org.openPosting(recruiter, org.member("hiring_manager")), "submitted");
        ApiClient browser = signedIn(recruiter.email());

        assertThat(browser.post(stagePath(org, application), nextStage(0), null).status()).isEqualTo(403);
        assertThat(browser.post(stagePath(org, application), nextStage(0), "not-the-token").status()).isEqualTo(403);
        assertUnchanged(application);
    }

    @Test
    void failedSignInsLookTheSameWhateverWentWrong() {
        TestOrganization org = newOrganization();
        Member member = org.member("recruiter");
        Member disabled = org.member("recruiter");
        jdbc.update("UPDATE app_users SET enabled = false WHERE id = ?", disabled.id());

        Response unknown = client().login("nobody-" + UUID.randomUUID() + "@example.org", TestOrganization.PASSWORD);
        Response wrongPassword = client().login(member.email(), "wrong-password-123456");
        Response disabledAccount = client().login(disabled.email(), TestOrganization.PASSWORD);

        assertThat(unknown.status()).isEqualTo(401);
        assertThat(wrongPassword).isEqualTo(unknown);
        assertThat(disabledAccount).isEqualTo(unknown);
    }

    @Test
    void removingAMembershipAppliesToSessionsAlreadyOpen() {
        TestOrganization org = newOrganization();
        Member recruiter = org.member("recruiter");
        UUID application = org.application(org.openPosting(recruiter, org.member("hiring_manager")), "submitted");
        ApiClient browser = signedIn(recruiter.email());
        assertThat(browser.get(applicationPath(org, application)).status()).isEqualTo(200);

        org.removeMember(recruiter);

        assertThat(browser.get(applicationPath(org, application)).status()).isEqualTo(404);
        assertThat(browser.post(stagePath(org, application), nextStage(0)).status()).isEqualTo(404);
        assertUnchanged(application);
    }

    @Test
    void anotherOrganizationsRecordsAreNotFoundUnderEitherOrganization() {
        TestOrganization victim = newOrganization();
        Member victimRecruiter = victim.member("recruiter");
        Posting posting = victim.openPosting(victimRecruiter, victim.member("hiring_manager"));
        UUID application = victim.application(posting, "interview");
        Member victimInterviewer = victim.member("interviewer");

        TestOrganization other = newOrganization();
        ApiClient intruder = signedIn(other.member("admin").email());

        // Under the victim's organization: the organization itself is hidden.
        Response viaVictim = intruder.get(applicationPath(victim, application));
        assertThat(viaVictim.status()).isEqualTo(404);
        assertThat(viaVictim.body().path("message").asText()).isEqualTo("Organization not found.");
        // Under the intruder's own organization: the record does not exist there.
        assertThat(intruder.get(applicationPath(other, application)).status()).isEqualTo(404);
        assertThat(intruder.get(applicationPath(other, application) + "/interviews").status()).isEqualTo(404);
        assertThat(intruder.get(applicationPath(other, application) + "/scorecards").status()).isEqualTo(404);
        assertThat(intruder.get("/v1/organizations/" + other.id + "/jobs/" + posting.id() + "/applications").status())
                .isEqualTo(404);

        assertThat(intruder.post(stagePath(other, application), nextStage(0)).status()).isEqualTo(404);
        assertThat(intruder.post(stagePath(victim, application), nextStage(0)).status()).isEqualTo(404);
        ObjectNode schedule = ApiClient.JSON.createObjectNode()
                .put("title", "Probe").put("format", "video").put("startsAt", "2099-01-01T10:00")
                .put("timeZone", "Europe/Madrid").put("durationMinutes", 30);
        schedule.putArray("interviewerIds").add(victimInterviewer.id().toString());
        assertThat(intruder.post(applicationPath(other, application) + "/interviews", schedule).status())
                .isEqualTo(404);
        assertThat(intruder.post("/v1/organizations/" + other.id + "/applicants/"
                + applicantOf(application) + "/erasure", ApiClient.JSON.createObjectNode().put("reason", "applicant_request"))
                .status()).isEqualTo(404);

        assertUnchanged(application);
        assertThat(count("SELECT count(*) FROM interviews WHERE application_id = ?", application)).isZero();
        assertThat(count("SELECT count(*) FROM applicants WHERE id = ?", applicantOf(application))).isEqualTo(1);
    }

    private UUID applicantOf(UUID application) {
        return jdbc.queryForObject("SELECT applicant_id FROM applications WHERE id = ?", UUID.class, application);
    }

    private void assertUnchanged(UUID application) {
        assertThat(jdbc.queryForObject("SELECT version FROM applications WHERE id = ?", Long.class, application))
                .isZero();
        assertThat(count("SELECT count(*) FROM stage_transitions WHERE application_id = ?", application)).isZero();
    }

    private static String applicationPath(TestOrganization org, UUID application) {
        return "/v1/organizations/" + org.id + "/applications/" + application;
    }

    private static String stagePath(TestOrganization org, UUID application) {
        return applicationPath(org, application) + "/stage";
    }

    private static ObjectNode nextStage(long version) {
        return ApiClient.JSON.createObjectNode().put("stage", "screening").put("version", version);
    }
}
