package com.talentforge.api.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.talentforge.api.it.ApiClient.Response;
import com.talentforge.api.it.TestOrganization.Member;
import com.talentforge.api.it.TestOrganization.Posting;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Requests that arrive at the same moment over real HTTP: exactly one write
 * wins where only one may, and the losers get the documented error with
 * nothing half-written.
 */
@EnabledIfEnvironmentVariable(named = PostgresIntegrationTest.DB_URL_VARIABLE, matches = ".+")
class ConcurrentWritesIT extends PostgresIntegrationTest {

    private static final int RACERS = 8;

    @Test
    void simultaneousApplicationsFromOnePersonStoreOneApplication() throws Exception {
        TestOrganization org = newOrganization();
        Posting posting = org.openPosting(org.member("recruiter"), org.member("hiring_manager"));
        String path = "/v1/public/organizations/" + org.slug + "/jobs/" + posting.id() + "/applications";
        // Two people, each sending six spellings of their email at once.
        String[] spellings = {"sam.lee@example.org", "Sam.Lee@Example.org", " sam.lee@example.org ",
                "kim.ito@example.org", "KIM.ITO@EXAMPLE.ORG", "kim.ito@example.org "};

        List<Response> responses = race(12, i -> {
            ApiClient visitor = client();
            visitor.refreshCsrf();
            ObjectNode body = ApiClient.JSON.createObjectNode()
                    .put("fullName", "Racer " + i)
                    .put("email", spellings[i % spellings.length])
                    .put("privacyConsent", true);
            return () -> visitor.post(path, body);
        });

        assertThat(responses).extracting(Response::status).containsOnly(202);
        assertThat(responses).extracting(r -> r.body().toString()).containsOnly(responses.get(0).body().toString());
        assertThat(count("SELECT count(*) FROM applicants WHERE organization_id = ?", org.id)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM applications WHERE job_posting_id = ?", posting.id())).isEqualTo(2);
        // The first writer's name is kept; later attempts never overwrite it.
        assertThat(jdbc.queryForList("SELECT full_name FROM applicants WHERE organization_id = ?", String.class, org.id))
                .allMatch(name -> name.startsWith("Racer "));
    }

    @Test
    void simultaneousStageMovesFromOneVersionLetOneWin() throws Exception {
        TestOrganization org = newOrganization();
        Member recruiter = org.member("recruiter");
        Member admin = org.member("admin");
        UUID application = org.application(org.openPosting(recruiter, org.member("hiring_manager")), "submitted");
        String path = "/v1/organizations/" + org.id + "/applications/" + application + "/stage";
        List<ApiClient> staff = List.of(signedIn(recruiter.email()), signedIn(admin.email()));

        List<Response> responses = race(RACERS, i -> () -> staff.get(i % 2).post(path,
                ApiClient.JSON.createObjectNode().put("stage", "screening").put("version", 0)));

        assertThat(responses).filteredOn(r -> r.status() == 200).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 409).hasSize(RACERS - 1)
                .extracting(Response::code).containsOnly("stale_version");
        assertThat(count("SELECT count(*) FROM stage_transitions WHERE application_id = ?", application)).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT stage, version FROM applications WHERE id = ?", application))
                .containsEntry("stage", "screening").containsEntry("version", 1L);
    }

    @Test
    void simultaneousBookingsOfOneInterviewerKeepOneInterview() throws Exception {
        TestOrganization org = newOrganization();
        Member recruiter = org.member("recruiter");
        Member interviewer = org.member("interviewer");
        Posting posting = org.openPosting(recruiter, org.member("hiring_manager"));
        List<UUID> applications = new ArrayList<>();
        for (int i = 0; i < RACERS; i++) {
            applications.add(org.application(posting, "interview"));
        }
        ApiClient client = signedIn(recruiter.email());
        String start = LocalDate.now(ZoneOffset.UTC).plusDays(10) + "T10:00";

        // Different candidates, same interviewer, slots overlapping by at least 30 minutes.
        List<Response> responses = race(RACERS, i -> () -> client.post(
                "/v1/organizations/" + org.id + "/applications/" + applications.get(i) + "/interviews",
                schedule(i % 2 == 0 ? start : start.replace("T10:00", "T10:30"), interviewer.id())));

        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 409).hasSize(RACERS - 1)
                .extracting(Response::code).containsOnly("scheduling_conflict");
        assertThat(count("""
                SELECT count(*) FROM interviews i JOIN interview_interviewers ii ON ii.interview_id = i.id
                WHERE ii.user_id = ? AND i.status = 'scheduled'
                """, interviewer.id())).isEqualTo(1);
    }

    @Test
    void simultaneousBookingsOfOneCandidateKeepOneInterview() throws Exception {
        TestOrganization org = newOrganization();
        Member recruiter = org.member("recruiter");
        UUID application = org.application(org.openPosting(recruiter, org.member("hiring_manager")), "interview");
        List<Member> interviewers = new ArrayList<>();
        for (int i = 0; i < RACERS; i++) {
            interviewers.add(org.member("interviewer"));
        }
        ApiClient client = signedIn(recruiter.email());
        String start = LocalDate.now(ZoneOffset.UTC).plusDays(12) + "T15:00";

        List<Response> responses = race(RACERS, i -> () -> client.post(
                "/v1/organizations/" + org.id + "/applications/" + application + "/interviews",
                schedule(start, interviewers.get(i).id())));

        assertThat(responses).filteredOn(r -> r.status() == 201).hasSize(1);
        assertThat(responses).filteredOn(r -> r.status() == 409).hasSize(RACERS - 1)
                .extracting(Response::code).containsOnly("scheduling_conflict");
        assertThat(count("SELECT count(*) FROM interviews WHERE application_id = ?", application)).isEqualTo(1);
        assertThat(count("""
                SELECT count(*) FROM interview_interviewers ii JOIN interviews i ON i.id = ii.interview_id
                WHERE i.application_id = ?
                """, application)).isEqualTo(1);
    }

    private static ObjectNode schedule(String localStart, UUID interviewer) {
        ObjectNode body = ApiClient.JSON.createObjectNode()
                .put("title", "Technical interview")
                .put("format", "video")
                .put("startsAt", localStart)
                .put("timeZone", "Europe/Madrid")
                .put("durationMinutes", 60);
        body.putArray("interviewerIds").add(interviewer.toString());
        return body;
    }

    interface Racer {
        Callable<Response> prepare(int index);
    }

    /**
     * Prepares every request first (sign-in, CSRF), then releases them
     * together and waits for all answers.
     */
    private static List<Response> race(int count, Racer racer) throws Exception {
        List<Callable<Response>> calls = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            calls.add(racer.prepare(i));
        }
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            CountDownLatch ready = new CountDownLatch(count);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Response>> futures = new ArrayList<>();
            for (Callable<Response> call : calls) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return call.call();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Response> responses = new ArrayList<>();
            for (Future<Response> future : futures) {
                responses.add(future.get(60, TimeUnit.SECONDS));
            }
            return responses;
        } finally {
            pool.shutdownNow();
        }
    }
}
