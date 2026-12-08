package com.talentforge.api.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.application.ApplicationStage;
import com.talentforge.api.identity.AppUserDetails;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.posting.JobPosting;
import com.talentforge.api.posting.JobPostingRepository;
import com.talentforge.api.report.FunnelQueries.CohortApplication;
import com.talentforge.api.report.FunnelQueries.FirstReach;
import com.talentforge.api.security.SecurityConfig;
import com.talentforge.api.web.ApiExceptionHandler;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP contract of the funnel report through the real service and access checks; queries are fakes. */
@WebMvcTest(FunnelReportController.class)
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrganizationAccess.class, FunnelReportService.class,
        FunnelReportControllerTest.FixedClock.class})
class FunnelReportControllerTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-4000-8000-0000000000bb");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID RECRUITER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID INTERVIEWER = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID POSTING = UUID.fromString("00000000-0000-4000-8000-00000000d001");
    private static final Instant NOW = Instant.parse("2026-12-08T15:30:00Z");
    private static final String URL = "/v1/organizations/{o}/reports/funnel";

    @TestConfiguration
    static class FixedClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private MembershipRepository memberships;

    @MockitoBean
    private JobPostingRepository postings;

    @MockitoBean
    private FunnelQueries queries;

    private final List<CohortApplication> cohort = new ArrayList<>();
    private final List<FirstReach> reaches = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        Map<UUID, Role> roles = Map.of(ADMIN, Role.ADMIN, RECRUITER, Role.RECRUITER, MANAGER,
                Role.HIRING_MANAGER, INTERVIEWER, Role.INTERVIEWER);
        when(memberships.findRole(any(), any())).thenAnswer(call -> ORG.equals(call.getArgument(0))
                ? Optional.ofNullable(roles.get(call.<UUID>getArgument(1)))
                : Optional.empty());

        var constructor = JobPosting.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        JobPosting posting = constructor.newInstance();
        ReflectionTestUtils.setField(posting, "id", POSTING);
        ReflectionTestUtils.setField(posting, "organizationId", ORG);
        ReflectionTestUtils.setField(posting, "title", "Platform Engineer");
        when(postings.findByOrganizationIdAndId(any(), any())).thenAnswer(call ->
                ORG.equals(call.getArgument(0)) && POSTING.equals(call.getArgument(1))
                        ? Optional.of(posting)
                        : Optional.empty());

        OffsetDateTime submitted = OffsetDateTime.of(2026, 11, 2, 10, 0, 0, 0, ZoneOffset.UTC);
        UUID a = new UUID(0, 1);
        UUID b = new UUID(0, 2);
        cohort.add(new CohortApplication(a, submitted, ApplicationStage.INTERVIEW, null));
        cohort.add(new CohortApplication(b, submitted, ApplicationStage.REJECTED, ApplicationStage.SCREENING));
        reaches.add(new FirstReach(a, ApplicationStage.SCREENING, submitted.plusHours(36)));
        reaches.add(new FirstReach(a, ApplicationStage.INTERVIEW, submitted.plusHours(100)));
        reaches.add(new FirstReach(b, ApplicationStage.SCREENING, submitted.plusHours(12)));
        reaches.add(new FirstReach(b, ApplicationStage.REJECTED, submitted.plusHours(20)));
        when(queries.cohort(any(), any(), any(), any(), anyInt())).thenAnswer(call ->
                ORG.equals(call.getArgument(0)) ? cohort : List.of());
        when(queries.firstReaches(any(), any(), any(), any())).thenAnswer(call ->
                ORG.equals(call.getArgument(0)) ? reaches : List.of());
    }

    private static AppUserDetails as(UUID id) {
        return new AppUserDetails(id, "someone@example.org", "Someone", null, true);
    }

    @Test
    void recruiterGetsTheFunnelForTheLastNinetyDaysByDefault() throws Exception {
        mvc.perform(get(URL, ORG).with(user(as(RECRUITER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.range.from").value("2026-09-10"))
                .andExpect(jsonPath("$.range.to").value("2026-12-08"))
                .andExpect(jsonPath("$.range.timeZone").value("UTC"))
                .andExpect(jsonPath("$.posting").doesNotExist())
                .andExpect(jsonPath("$.applications").value(2))
                .andExpect(jsonPath("$.funnel.length()").value(5))
                .andExpect(jsonPath("$.funnel[0].stage").value("submitted"))
                .andExpect(jsonPath("$.funnel[0].reached").value(2))
                .andExpect(jsonPath("$.funnel[1].stage").value("screening"))
                .andExpect(jsonPath("$.funnel[1].reached").value(2))
                .andExpect(jsonPath("$.funnel[1].conversionFromPrevious").value(1.0))
                .andExpect(jsonPath("$.funnel[1].timeToReach.samples").value(2))
                .andExpect(jsonPath("$.funnel[1].timeToReach.medianHours").value(12.0))
                .andExpect(jsonPath("$.funnel[1].timeToReach.p90Hours").value(36.0))
                .andExpect(jsonPath("$.funnel[2].reached").value(1))
                .andExpect(jsonPath("$.funnel[2].conversionFromPrevious").value(0.5))
                .andExpect(jsonPath("$.funnel[3].timeToReach").doesNotExist())
                .andExpect(jsonPath("$.funnel[3].conversionFromPrevious").value(0.0))
                .andExpect(jsonPath("$.funnel[4].conversionFromPrevious").doesNotExist())
                .andExpect(jsonPath("$.currentStages.interview").value(1))
                .andExpect(jsonPath("$.currentStages.rejected").value(1))
                .andExpect(jsonPath("$.currentStages.withdrawn").value(0))
                .andExpect(jsonPath("$.exits[1].fromStage").value("screening"))
                .andExpect(jsonPath("$.exits[1].rejected").value(1))
                .andExpect(jsonPath("$.generatedAt").value("2026-12-08T15:30:00Z"));

        ArgumentCaptor<OffsetDateTime> from = ArgumentCaptor.forClass(OffsetDateTime.class);
        ArgumentCaptor<OffsetDateTime> to = ArgumentCaptor.forClass(OffsetDateTime.class);
        verify(queries).cohort(eq(ORG), isNull(), from.capture(), to.capture(),
                eq(FunnelReportService.MAX_APPLICATIONS + 1));
        assertThat(from.getValue()).isEqualTo(OffsetDateTime.parse("2026-09-10T00:00:00Z"));
        assertThat(to.getValue()).isEqualTo(OffsetDateTime.parse("2026-12-09T00:00:00Z"));
    }

    @Test
    void explicitRangeAndPostingAreInclusiveUtcDays() throws Exception {
        mvc.perform(get(URL, ORG).param("from", "2026-11-01").param("to", "2026-11-30")
                        .param("postingId", POSTING.toString()).with(user(as(MANAGER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.range.from").value("2026-11-01"))
                .andExpect(jsonPath("$.range.to").value("2026-11-30"))
                .andExpect(jsonPath("$.posting.id").value(POSTING.toString()))
                .andExpect(jsonPath("$.posting.title").value("Platform Engineer"));

        verify(queries).cohort(ORG, POSTING, OffsetDateTime.parse("2026-11-01T00:00:00Z"),
                OffsetDateTime.parse("2026-12-01T00:00:00Z"), FunnelReportService.MAX_APPLICATIONS + 1);
        verify(queries).firstReaches(ORG, POSTING, OffsetDateTime.parse("2026-11-01T00:00:00Z"),
                OffsetDateTime.parse("2026-12-01T00:00:00Z"));
    }

    @Test
    void singleDayAndFullYearRangesAreAccepted() throws Exception {
        mvc.perform(get(URL, ORG).param("from", "2026-11-05").param("to", "2026-11-05").with(user(as(ADMIN))))
                .andExpect(status().isOk());
        mvc.perform(get(URL, ORG).param("from", "2025-12-08").param("to", "2026-12-08").with(user(as(ADMIN))))
                .andExpect(status().isOk());
    }

    @Test
    void responseCarriesNoApplicantOrApplicationIds() throws Exception {
        String body = mvc.perform(get(URL, ORG).with(user(as(RECRUITER))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(new UUID(0, 1).toString(), new UUID(0, 2).toString(), "applicant");
    }

    @Test
    void interviewerIsForbidden() throws Exception {
        mvc.perform(get(URL, ORG).with(user(as(INTERVIEWER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("forbidden"));
        verify(queries, never()).cohort(any(), any(), any(), any(), anyInt());
    }

    @Test
    void nonMemberGetsNotFound() throws Exception {
        mvc.perform(get(URL, OTHER_ORG).with(user(as(RECRUITER))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("not_found"));
        verify(queries, never()).cohort(any(), any(), any(), any(), anyInt());
    }

    @Test
    void signedOutIsUnauthorized() throws Exception {
        mvc.perform(get(URL, ORG)).andExpect(status().isUnauthorized());
    }

    @Test
    void postingOfAnotherOrganizationIsNotFound() throws Exception {
        mvc.perform(get(URL, ORG).param("postingId", UUID.randomUUID().toString()).with(user(as(RECRUITER))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Job posting not found."));
        verify(queries, never()).cohort(any(), any(), any(), any(), anyInt());
    }

    @Test
    void invalidParametersAre400() throws Exception {
        for (String[] p : List.of(
                new String[] {"from", "2026-13-01"},
                new String[] {"to", "yesterday"},
                new String[] {"postingId", "not-a-uuid"})) {
            mvc.perform(get(URL, ORG).param(p[0], p[1]).with(user(as(RECRUITER))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("invalid_parameter"));
        }
        mvc.perform(get(URL, ORG).param("from", "2026-11-02").param("to", "2026-11-01").with(user(as(RECRUITER))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Parameter 'from' must not be after 'to'."));
        mvc.perform(get(URL, ORG).param("from", "2025-12-07").param("to", "2026-12-08").with(user(as(RECRUITER))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_parameter"));
        // Only 'to' given: 'from' defaults to 89 days earlier.
        mvc.perform(get(URL, ORG).param("to", "2026-03-31").with(user(as(RECRUITER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.range.from").value("2026-01-01"));
        verify(queries, never()).cohort(any(), any(), eq(OffsetDateTime.parse("2025-12-07T00:00:00Z")), any(),
                anyInt());
    }

    @Test
    void tooLargeCohortIsRefused() throws Exception {
        List<CohortApplication> huge = IntStream.range(0, FunnelReportService.MAX_APPLICATIONS + 1)
                .mapToObj(i -> new CohortApplication(new UUID(1, i), OffsetDateTime.parse("2026-11-02T10:00:00Z"),
                        ApplicationStage.SUBMITTED, null))
                .toList();
        when(queries.cohort(any(), any(), any(), any(), anyInt())).thenReturn(huge);

        mvc.perform(get(URL, ORG).with(user(as(RECRUITER))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_parameter"));
        verify(queries, never()).firstReaches(any(), any(), any(), any());
    }
}
