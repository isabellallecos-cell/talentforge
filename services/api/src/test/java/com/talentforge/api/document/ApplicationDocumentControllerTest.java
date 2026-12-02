package com.talentforge.api.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.application.ApplicationRepository;
import com.talentforge.api.identity.AppUserDetails;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.security.SecurityConfig;
import com.talentforge.api.web.ApiExceptionHandler;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Recruiter access to application documents through the real
 * {@link ApplicationDocumentService} and {@link OrganizationAccess}; the
 * repositories are in-memory.
 */
@WebMvcTest(ApplicationDocumentController.class)
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrganizationAccess.class,
        ApplicationDocumentService.class})
class ApplicationDocumentControllerTest {

    private static final UUID ORG = UUID.fromString("00000000-0000-4000-8000-0000000000aa");
    private static final UUID OTHER_ORG = UUID.fromString("00000000-0000-4000-8000-0000000000bb");
    private static final UUID ADMIN = UUID.fromString("00000000-0000-4000-8000-000000000009");
    private static final UUID RECRUITER = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID MANAGER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID INTERVIEWER = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID OUTSIDER = UUID.fromString("00000000-0000-4000-8000-000000000077");
    private static final UUID APPLICATION = UUID.fromString("00000000-0000-4000-8000-00000000a001");
    private static final UUID FOREIGN_APPLICATION = UUID.fromString("00000000-0000-4000-8000-00000000b001");
    private static final OffsetDateTime UPLOADED = OffsetDateTime.of(2026, 3, 10, 8, 30, 0, 0, ZoneOffset.UTC);

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private MembershipRepository memberships;

    @MockitoBean
    private ApplicationRepository applications;

    @MockitoBean
    private ApplicationDocumentRepository documents;

    private final Map<UUID, ApplicationDocument> stored = new HashMap<>();

    @BeforeEach
    void setUp() {
        Map<UUID, Role> roles = Map.of(ADMIN, Role.ADMIN, RECRUITER, Role.RECRUITER, MANAGER, Role.HIRING_MANAGER,
                INTERVIEWER, Role.INTERVIEWER);
        when(memberships.findRole(any(), any())).thenAnswer(call -> ORG.equals(call.getArgument(0))
                ? Optional.ofNullable(roles.get(call.<UUID>getArgument(1)))
                : OTHER_ORG.equals(call.getArgument(0)) && OUTSIDER.equals(call.getArgument(1))
                        ? Optional.of(Role.ADMIN)
                        : Optional.empty());
        when(applications.existsByOrganizationIdAndId(any(), any())).thenAnswer(call ->
                (ORG.equals(call.getArgument(0)) && APPLICATION.equals(call.getArgument(1)))
                        || (OTHER_ORG.equals(call.getArgument(0)) && FOREIGN_APPLICATION.equals(call.getArgument(1))));
        when(documents.findByOrganizationIdAndApplicationIdAndId(any(), any(), any())).thenAnswer(call -> Optional
                .ofNullable(stored.get(call.<UUID>getArgument(2)))
                .filter(d -> d.getOrganizationId().equals(call.getArgument(0))
                        && d.getApplicationId().equals(call.getArgument(1))));
        when(documents.findSummaries(any(), any())).thenAnswer(call -> stored.values().stream()
                .filter(d -> d.getOrganizationId().equals(call.getArgument(0))
                        && d.getApplicationId().equals(call.getArgument(1)))
                .map(ApplicationDocumentControllerTest::summary)
                .toList());
        when(documents.deleteScoped(any(), any(), any())).thenAnswer(call -> {
            Optional<ApplicationDocument> found = Optional.ofNullable(stored.get(call.<UUID>getArgument(2)))
                    .filter(d -> d.getOrganizationId().equals(call.getArgument(0))
                            && d.getApplicationId().equals(call.getArgument(1)));
            found.ifPresent(d -> stored.remove(d.getId()));
            return found.isPresent() ? 1 : 0;
        });
    }

    private UUID store(UUID organizationId, UUID applicationId, String fileName, byte[] content) {
        ApplicationDocument document = ApplicationDocument.resume(UUID.randomUUID(), organizationId, applicationId,
                ResumeValidator.validate(fileName, content), UPLOADED);
        stored.put(document.getId(), document);
        return document.getId();
    }

    private static ApplicationDocumentRepository.Summary summary(ApplicationDocument d) {
        return new ApplicationDocumentRepository.Summary() {
            public UUID getId() {
                return d.getId();
            }

            public String getKind() {
                return d.getKind();
            }

            public String getFileName() {
                return d.getFileName();
            }

            public String getContentType() {
                return d.getContentType();
            }

            public int getSizeBytes() {
                return d.getSizeBytes();
            }

            public String getSha256() {
                return d.getSha256();
            }

            public OffsetDateTime getUploadedAt() {
                return d.getUploadedAt();
            }
        };
    }

    private static AppUserDetails as(UUID id) {
        return new AppUserDetails(id, "someone@example.org", "Someone", null, true);
    }

    private static String base(UUID organizationId, UUID applicationId) {
        return "/v1/organizations/" + organizationId + "/applications/" + applicationId + "/documents";
    }

    @Test
    void recruitersAndHiringManagersListDocumentMetadata() throws Exception {
        UUID id = store(ORG, APPLICATION, "Ada CV.pdf", ResumeFixtures.pdf());

        for (UUID viewer : List.of(ADMIN, RECRUITER, MANAGER)) {
            mvc.perform(get(base(ORG, APPLICATION)).with(user(as(viewer))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].id").value(id.toString()))
                    .andExpect(jsonPath("$[0].kind").value("resume"))
                    .andExpect(jsonPath("$[0].fileName").value("Ada CV.pdf"))
                    .andExpect(jsonPath("$[0].contentType").value("application/pdf"))
                    .andExpect(jsonPath("$[0].sizeBytes").value(ResumeFixtures.pdf().length))
                    .andExpect(jsonPath("$[0].sha256").isString())
                    .andExpect(jsonPath("$[0].content").doesNotExist());
        }
    }

    @Test
    void downloadsAreAttachmentsWithTheDetectedTypeAndNoSniffing() throws Exception {
        UUID id = store(ORG, APPLICATION, "Zürich CV.txt", ResumeFixtures.text());

        mvc.perform(get(base(ORG, APPLICATION) + "/" + id + "/content").with(user(as(RECRUITER))))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/plain;charset=utf-8"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"=?UTF-8?Q?Z=C3=BCrich_CV.txt?=\"; filename*=UTF-8''Z%C3%BCrich%20CV.txt"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; sandbox"))
                .andExpect(header().string("Cache-Control", "no-store, private"))
                .andExpect(content().bytes(ResumeFixtures.text()));
    }

    @Test
    void interviewersAreForbiddenAndOutsidersSeeNotFound() throws Exception {
        UUID id = store(ORG, APPLICATION, "cv.pdf", ResumeFixtures.pdf());

        mvc.perform(get(base(ORG, APPLICATION)).with(user(as(INTERVIEWER))))
                .andExpect(status().isForbidden());
        mvc.perform(get(base(ORG, APPLICATION) + "/" + id + "/content").with(user(as(INTERVIEWER))))
                .andExpect(status().isForbidden());
        mvc.perform(get(base(ORG, APPLICATION) + "/" + id + "/content").with(user(as(OUTSIDER))))
                .andExpect(status().isNotFound());
        mvc.perform(get(base(ORG, APPLICATION))).andExpect(status().isUnauthorized());
    }

    @Test
    void documentsOfAnotherOrganizationOrApplicationAreNotFound() throws Exception {
        UUID foreign = store(OTHER_ORG, FOREIGN_APPLICATION, "cv.pdf", ResumeFixtures.pdf());
        UUID own = store(ORG, APPLICATION, "cv.pdf", ResumeFixtures.pdf());

        mvc.perform(get(base(ORG, FOREIGN_APPLICATION)).with(user(as(ADMIN))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Document not found."));
        mvc.perform(get(base(ORG, APPLICATION) + "/" + foreign + "/content").with(user(as(ADMIN))))
                .andExpect(status().isNotFound());
        mvc.perform(get(base(ORG, FOREIGN_APPLICATION) + "/" + own + "/content").with(user(as(ADMIN))))
                .andExpect(status().isNotFound());
        mvc.perform(delete(base(ORG, APPLICATION) + "/" + foreign).with(csrf()).with(user(as(ADMIN))))
                .andExpect(status().isNotFound());
        assertThat(stored).containsKey(foreign);
    }

    @Test
    void recruitersDeleteDocumentsButHiringManagersCannot() throws Exception {
        UUID id = store(ORG, APPLICATION, "cv.docx", ResumeFixtures.docx());

        mvc.perform(delete(base(ORG, APPLICATION) + "/" + id).with(csrf()).with(user(as(MANAGER))))
                .andExpect(status().isForbidden());
        assertThat(stored).containsKey(id);
        verify(documents, never()).deleteScoped(any(), any(), any());

        mvc.perform(delete(base(ORG, APPLICATION) + "/" + id).with(user(as(RECRUITER))))
                .andExpect(status().isForbidden());
        mvc.perform(delete(base(ORG, APPLICATION) + "/" + id).with(csrf()).with(user(as(RECRUITER))))
                .andExpect(status().isNoContent());
        assertThat(stored).doesNotContainKey(id);
        mvc.perform(delete(base(ORG, APPLICATION) + "/" + id).with(csrf()).with(user(as(RECRUITER))))
                .andExpect(status().isNotFound());
        mvc.perform(get(base(ORG, APPLICATION) + "/" + id + "/content").with(user(as(RECRUITER))))
                .andExpect(status().isNotFound());
    }
}
