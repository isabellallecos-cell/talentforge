package com.talentforge.api.application;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.access.Permission;
import com.talentforge.api.application.ApplicationResponse.ApplicantSummary;
import com.talentforge.api.identity.Role;
import com.talentforge.api.identity.UserAccount;
import com.talentforge.api.identity.UserAccountRepository;
import com.talentforge.api.requisition.PersonRef;
import com.talentforge.api.web.ApiError.FieldIssue;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recruiter view of one application and its stage moves. Reading needs
 * {@code candidates:view}; moving needs {@code candidates:manage}. Each move
 * checks the client's version, applies {@link ApplicationPipeline} and writes
 * one {@link StageTransition} in the same transaction. Logs carry IDs and
 * stages only — never names, emails or reasons.
 */
@Service
public class ApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ApplicationService.class);

    private final OrganizationAccess access;
    private final ApplicationRepository applications;
    private final ApplicantRepository applicants;
    private final StageTransitionRepository transitions;
    private final UserAccountRepository users;
    private final Clock clock;

    public ApplicationService(OrganizationAccess access, ApplicationRepository applications,
            ApplicantRepository applicants, StageTransitionRepository transitions, UserAccountRepository users,
            Clock clock) {
        this.access = access;
        this.applications = applications;
        this.applicants = applicants;
        this.transitions = transitions;
        this.users = users;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ApplicationResponse get(UUID userId, UUID organizationId, UUID applicationId) {
        Role role = access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        return toResponse(load(organizationId, applicationId), role);
    }

    @Transactional
    public ApplicationResponse changeStage(UUID userId, UUID organizationId, UUID applicationId,
            StageChangeRequest request) {
        Role role = access.require(userId, organizationId, ApplicationPipeline.MOVE_PERMISSION);
        ApplicationStage to = ApplicationStage.parse(request.stage()).orElseThrow(() ->
                new ApplicationValidationException(new FieldIssue("stage", "must be one of " + stageNames())));
        Application application = load(organizationId, applicationId);
        if (!Objects.equals(application.getVersion(), request.version())) {
            throw StageChangeException.staleVersion();
        }
        ApplicationStage from = application.getStage();
        if (!ApplicationPipeline.canMove(from, to)) {
            log.info("application {} move {} -> {} refused for user {} in organization {}", applicationId,
                    from.dbValue(), to.dbValue(), userId, organizationId);
            throw StageChangeException.invalidTransition(from, to);
        }
        String reason = blankToNull(request.reason());
        if (reason == null && ApplicationPipeline.requiresReason(from, to)) {
            throw new ApplicationValidationException(
                    new FieldIssue("reason", "a reason is required to move from " + from.dbValue() + " to "
                            + to.dbValue()));
        }
        OffsetDateTime now = now();
        application.moveTo(to, now);
        try {
            application = applications.saveAndFlush(application);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw StageChangeException.staleVersion();
        }
        transitions.save(new StageTransition(application, userId, from, reason, now));
        log.info("application {} moved {} -> {} (version {}) by user {} in organization {}", applicationId,
                from.dbValue(), to.dbValue(), application.getVersion(), userId, organizationId);
        return toResponse(application, role);
    }

    @Transactional(readOnly = true)
    public List<StageTransitionResponse> history(UUID userId, UUID organizationId, UUID applicationId) {
        access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        load(organizationId, applicationId);
        List<StageTransition> found =
                transitions.findByOrganizationIdAndApplicationIdOrderByVersionAsc(organizationId, applicationId);
        Map<UUID, String> names = users.findAllById(
                        found.stream().map(StageTransition::getActorId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(UserAccount::getId, UserAccount::getDisplayName, (a, b) -> a));
        return found.stream()
                .map(t -> new StageTransitionResponse(t.getId(), t.getFromStage().dbValue(), t.getToStage().dbValue(),
                        new PersonRef(t.getActorId(), names.get(t.getActorId())), t.getReason(), t.getVersion(),
                        t.getCreatedAt()))
                .toList();
    }

    private Application load(UUID organizationId, UUID applicationId) {
        return applications.findByOrganizationIdAndId(organizationId, applicationId)
                .orElseThrow(ApplicationNotFoundException::new);
    }

    private ApplicationResponse toResponse(Application a, Role role) {
        Applicant applicant = applicants.findById(a.getApplicantId())
                .filter(found -> found.getOrganizationId().equals(a.getOrganizationId()))
                .orElseThrow(() -> new IllegalStateException("Applicant missing for application " + a.getId()));
        List<String> allowed = ApplicationPipeline.allowedTargets(a.getStage(), role).stream()
                .map(ApplicationStage::dbValue)
                .toList();
        return new ApplicationResponse(a.getId(), a.getOrganizationId(), a.getJobPostingId(),
                new ApplicantSummary(applicant.getId(), applicant.getFullName(), applicant.getEmail(),
                        applicant.getPhone()),
                a.getStage().dbValue(), a.getStageChangedAt(), a.getSource(), a.getCoverLetter(), a.getSubmittedAt(),
                a.getUpdatedAt(), a.getVersion(), allowed);
    }

    private static String stageNames() {
        return Arrays.stream(ApplicationStage.values()).map(ApplicationStage::dbValue)
                .collect(Collectors.joining(", "));
    }

    private OffsetDateTime now() {
        // PostgreSQL keeps microseconds; truncate so responses match what a reload returns.
        return OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
