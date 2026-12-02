package com.talentforge.api.careers;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentforge.api.document.ApplicationDocumentController;
import com.talentforge.api.document.ApplicationDocumentService;
import com.talentforge.api.posting.JobPostingController;
import com.talentforge.api.posting.JobPostingService;
import com.talentforge.api.security.SecurityConfig;
import com.talentforge.api.web.ApiExceptionHandler;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * What an anonymous visitor can reach. The security configuration opens
 * exactly three public routes (job list, job detail, apply); every other
 * method or path under the careers prefix, and every staff route for postings
 * and documents, must stop at the 401 envelope before a service is called.
 */
@WebMvcTest({CareersController.class, JobPostingController.class, ApplicationDocumentController.class})
@Import({SecurityConfig.class, ApiExceptionHandler.class})
class PublicAccessRulesTest {

    private static final String SLUG = "northwind-talent";
    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID JOB = UUID.fromString("00000000-0000-4000-8000-0000000000c1");
    private static final UUID APPLICATION = UUID.fromString("00000000-0000-4000-8000-0000000000d1");
    private static final UUID DOCUMENT = UUID.fromString("00000000-0000-4000-8000-0000000000e1");
    private static final String JOBS = "/v1/public/organizations/" + SLUG + "/jobs";
    private static final String STAFF_JOBS = "/v1/organizations/" + ORG + "/jobs";
    private static final String DOCUMENTS = "/v1/organizations/" + ORG + "/applications/" + APPLICATION
            + "/documents";
    private static final String APPLICATION_JSON = """
            {"fullName": "Ada Example", "email": "ada@example.org", "privacyConsent": true}
            """;

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private CareersService careers;

    @MockitoBean
    private JobPostingService postings;

    @MockitoBean
    private ApplicationDocumentService documents;

    private boolean publicCallsExpected;

    @BeforeEach
    void setUp() {
        PublicJob.PublicOrganization org = new PublicJob.PublicOrganization("Northwind Talent", SLUG);
        when(careers.openJobs(anyString())).thenReturn(new PublicJobList(org, List.of()));
        when(careers.apply(anyString(), any(), any(), any()))
                .thenReturn(new ApplicationReceipt("received", "Backend Engineer", "Northwind Talent"));
    }

    @AfterEach
    void nothingElseWasReached() {
        if (!publicCallsExpected) {
            verifyNoInteractions(careers);
        }
        verifyNoInteractions(postings, documents, userDetailsService);
    }

    @Test
    void theThreePublicRoutesNeedNoSession() throws Exception {
        publicCallsExpected = true;

        mvc.perform(get(JOBS)).andExpect(status().isOk())
                .andExpect(jsonPath("$.organization.slug").value(SLUG));
        mvc.perform(post(JOBS + "/" + JOB + "/applications").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(APPLICATION_JSON))
                .andExpect(status().isAccepted());
        mvc.perform(multipart(JOBS + "/" + JOB + "/applications")
                        .file(new MockMultipartFile("application", "", MediaType.APPLICATION_JSON_VALUE,
                                APPLICATION_JSON.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .with(csrf()))
                .andExpect(status().isAccepted());
    }

    static Stream<Arguments> closedToVisitors() {
        return Stream.of(
                // Other methods on the public paths.
                Arguments.of("PUT job", put(JOBS + "/" + JOB)),
                Arguments.of("PATCH job", patch(JOBS + "/" + JOB)),
                Arguments.of("DELETE job", delete(JOBS + "/" + JOB)),
                Arguments.of("POST job list", post(JOBS)),
                Arguments.of("list applications", get(JOBS + "/" + JOB + "/applications")),
                Arguments.of("DELETE applications", delete(JOBS + "/" + JOB + "/applications")),
                // Deeper paths under the public prefix are not opened by the wildcards.
                Arguments.of("one application", get(JOBS + "/" + JOB + "/applications/" + APPLICATION)),
                Arguments.of("documents of an application",
                        post(JOBS + "/" + JOB + "/applications/" + APPLICATION + "/documents")),
                Arguments.of("organization record", get("/v1/public/organizations/" + SLUG)),
                // Staff routes for postings.
                Arguments.of("staff posting list", get(STAFF_JOBS)),
                Arguments.of("publish", post(STAFF_JOBS).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requisitionId\": \"" + UUID.randomUUID() + "\"}")),
                Arguments.of("close", post(STAFF_JOBS + "/" + JOB + "/close")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\": 0}")),
                // Staff routes for resumes.
                Arguments.of("document list", get(DOCUMENTS)),
                Arguments.of("document download", get(DOCUMENTS + "/" + DOCUMENT + "/content")),
                Arguments.of("document delete", delete(DOCUMENTS + "/" + DOCUMENT)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("closedToVisitors")
    void everythingElseNeedsASignIn(String name, MockHttpServletRequestBuilder request) throws Exception {
        mvc.perform(request.with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("unauthenticated"));
    }

    @Test
    void aVisitorWithoutTheCsrfTokenIsRefusedBeforeSignInIsChecked() throws Exception {
        mvc.perform(post(JOBS + "/" + JOB + "/applications").contentType(MediaType.APPLICATION_JSON)
                        .content(APPLICATION_JSON))
                .andExpect(status().isForbidden());
        mvc.perform(delete(DOCUMENTS + "/" + DOCUMENT)).andExpect(status().isForbidden());
    }

    @Test
    void pathTricksDoNotReachStaffRoutes() throws Exception {
        // Spring Security's firewall rejects traversal and encoded separators outright.
        mvc.perform(get(JOBS + "/" + JOB + "/../../../../organizations/" + ORG + "/jobs"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/public/organizations/" + SLUG + "/jobs/" + JOB + "%2F..%2F..%2Fapplications"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/public/organizations/" + SLUG + "/jobs;jsessionid=x"))
                .andExpect(status().isBadRequest());
    }
}
