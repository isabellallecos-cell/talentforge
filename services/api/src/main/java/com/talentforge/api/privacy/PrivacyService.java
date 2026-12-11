package com.talentforge.api.privacy;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.access.Permission;
import com.talentforge.api.web.ApiError.FieldIssue;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Retention periods, retention runs and erasure of one applicant. Only IDs and
 * counts are logged or stored about what was deleted.
 */
@Service
public class PrivacyService {

    static final int MIN_DAYS = 30;
    static final int MAX_DAYS = 1095;
    static final Set<String> ERASURE_REASONS = Set.of("applicant_request", "duplicate", "entered_in_error");
    private static final int PAGE_SIZE = 50;

    private static final Logger log = LoggerFactory.getLogger(PrivacyService.class);

    /** The result of an erasure request: {@code created} is false when the applicant was already erased. */
    public record Erased(ErasureResponse erasure, boolean created) {
    }

    private final OrganizationAccess access;
    private final PrivacyStore store;
    private final Clock clock;
    private final int defaultApplicationDays;
    private final int defaultResumeDays;
    private final int batchLimit;

    public PrivacyService(OrganizationAccess access, PrivacyStore store, Clock clock,
            @Value("${talentforge.privacy.default-application-days:365}") int defaultApplicationDays,
            @Value("${talentforge.privacy.default-resume-days:180}") int defaultResumeDays,
            @Value("${talentforge.privacy.retention-batch-limit:1000}") int batchLimit) {
        if (defaultApplicationDays < MIN_DAYS || defaultApplicationDays > MAX_DAYS
                || defaultResumeDays < MIN_DAYS || defaultResumeDays > defaultApplicationDays) {
            throw new IllegalArgumentException("default retention periods must satisfy "
                    + MIN_DAYS + " <= resume days <= application days <= " + MAX_DAYS);
        }
        if (batchLimit < 1) {
            throw new IllegalArgumentException("retention batch limit must be positive");
        }
        this.access = access;
        this.store = store;
        this.clock = clock;
        this.defaultApplicationDays = defaultApplicationDays;
        this.defaultResumeDays = defaultResumeDays;
        this.batchLimit = batchLimit;
    }

    // ---- policy -------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public RetentionPolicyResponse policy(UUID userId, UUID organizationId) {
        access.require(userId, organizationId, Permission.PRIVACY_MANAGE);
        return policyOf(organizationId);
    }

    @Transactional
    public RetentionPolicyResponse updatePolicy(UUID userId, UUID organizationId, RetentionPolicyRequest request) {
        access.require(userId, organizationId, Permission.PRIVACY_MANAGE);
        validate(request);
        OffsetDateTime now = now();
        boolean saved;
        if (request.version() == null) {
            saved = store.findPolicy(organizationId).isEmpty() && store.insertPolicy(organizationId,
                    request.applicationDays(), request.resumeDays(), userId, now);
        } else {
            saved = store.updatePolicy(organizationId, request.applicationDays(), request.resumeDays(),
                    request.version(), userId, now);
        }
        if (!saved) {
            throw PrivacyRequestException.stalePolicy();
        }
        log.info("retention policy of organization {} set to {} days (applications) / {} days (resumes) by user {}",
                organizationId, request.applicationDays(), request.resumeDays(), userId);
        return policyOf(organizationId);
    }

    // ---- retention runs -----------------------------------------------------------------------------------

    @Transactional
    public RetentionRunResponse runNow(UUID userId, UUID organizationId, RetentionRunRequest request) {
        access.require(userId, organizationId, Permission.PRIVACY_MANAGE);
        boolean dryRun = request != null && Boolean.TRUE.equals(request.dryRun());
        return run(organizationId, "manual", userId, dryRun).orElseThrow(PrivacyRequestException::runInProgress);
    }

    /** Used by the scheduler; empty when another run holds the organization's lock. */
    @Transactional
    public Optional<RetentionRunResponse> runScheduled(UUID organizationId) {
        return run(organizationId, "scheduled", null, false);
    }

    @Transactional(readOnly = true)
    public RetentionRunResponse.Page runs(UUID userId, UUID organizationId) {
        access.require(userId, organizationId, Permission.PRIVACY_MANAGE);
        return new RetentionRunResponse.Page(store.recentRuns(organizationId, PAGE_SIZE).stream()
                .map(RetentionRunResponse::from).toList());
    }

    @Transactional(readOnly = true)
    public List<UUID> organizationIds() {
        return store.organizationIds();
    }

    private Optional<RetentionRunResponse> run(UUID organizationId, String source, UUID requestedBy, boolean dryRun) {
        if (!store.tryLockRetention(organizationId)) {
            log.info("retention run ({}) for organization {} skipped: another run holds the lock", source,
                    organizationId);
            return Optional.empty();
        }
        RetentionPolicyResponse policy = policyOf(organizationId);
        OffsetDateTime startedAt = now();
        OffsetDateTime applicationsBefore = startedAt.minusDays(policy.applicationDays());
        OffsetDateTime resumesBefore = startedAt.minusDays(policy.resumeDays());

        int resumes;
        int applications;
        int applicants;
        boolean moreDue;
        if (dryRun) {
            int cap = batchLimit + 1;
            int dueResumes = store.countDueResumes(organizationId, resumesBefore, cap);
            int dueApplications = store.countDueApplications(organizationId, applicationsBefore, cap);
            int dueApplicants = store.countApplicantsLeftWithoutApplications(organizationId, applicationsBefore, cap);
            moreDue = dueResumes > batchLimit || dueApplications > batchLimit || dueApplicants > batchLimit;
            resumes = Math.min(dueResumes, batchLimit);
            applications = Math.min(dueApplications, batchLimit);
            applicants = Math.min(dueApplicants, batchLimit);
        } else {
            List<UUID> resumeIds = store.lockDueResumes(organizationId, resumesBefore, batchLimit);
            resumes = store.deleteResumes(organizationId, resumeIds, resumesBefore);
            List<UUID> applicationIds = store.lockDueApplications(organizationId, applicationsBefore, batchLimit);
            resumes += store.countResumesOf(organizationId, applicationIds);
            applications = store.deleteApplications(organizationId, applicationIds, applicationsBefore);
            List<UUID> applicantIds = store.lockApplicantsWithoutApplications(organizationId, batchLimit);
            applicants = store.deleteApplicantsWithoutApplications(organizationId, applicantIds);
            moreDue = resumeIds.size() == batchLimit || applicationIds.size() == batchLimit
                    || applicantIds.size() == batchLimit;
        }

        PrivacyStore.RunRow row = new PrivacyStore.RunRow(UUID.randomUUID(), organizationId, source, requestedBy,
                dryRun, policy.applicationDays(), policy.resumeDays(), applicationsBefore, resumesBefore,
                applications, resumes, applicants, moreDue, startedAt, laterOf(startedAt, now()));
        store.insertRun(row);
        log.info("retention run {} ({}{}) in organization {}: {} applications, {} resumes, {} applicants{}",
                row.id(), source, dryRun ? ", dry run" : "", organizationId, applications, resumes, applicants,
                moreDue ? "; more due" : "");
        return Optional.of(RetentionRunResponse.from(row));
    }

    // ---- erasure ------------------------------------------------------------------------------------------

    @Transactional
    public Erased erase(UUID userId, UUID organizationId, UUID applicantId, ErasureRequest request) {
        access.require(userId, organizationId, Permission.PRIVACY_MANAGE);
        String reason = request == null ? null : request.reason();
        if (reason == null || !ERASURE_REASONS.contains(reason)) {
            throw new PrivacyValidationException(List.of(new FieldIssue("reason",
                    "Choose why the applicant is erased: applicant_request, duplicate or entered_in_error.")));
        }
        Optional<PrivacyStore.ErasureRow> earlier = store.findErasure(organizationId, applicantId);
        if (earlier.isPresent()) {
            return new Erased(ErasureResponse.from(earlier.get()), false);
        }
        if (!store.lockApplicant(organizationId, applicantId)) {
            // A concurrent request may have erased the applicant while we waited for the lock.
            return store.findErasure(organizationId, applicantId)
                    .map(row -> new Erased(ErasureResponse.from(row), false))
                    .orElseThrow(PrivacyRequestException::applicantNotFound);
        }
        OffsetDateTime now = now();
        OffsetDateTime dayStart = now.truncatedTo(ChronoUnit.DAYS);
        PrivacyStore.ErasureCounts counts = store.countForErasure(organizationId, applicantId, dayStart);
        store.deleteApplicant(organizationId, applicantId);
        PrivacyStore.ErasureRow row = new PrivacyStore.ErasureRow(UUID.randomUUID(), organizationId, applicantId,
                reason, userId, now, counts.applications(), counts.resumes(), counts.interviews(),
                counts.scorecards(), counts.summaries(), counts.summaryTokensToday());
        store.insertErasure(row);
        log.info("applicant {} erased from organization {} by user {} ({}): {} applications, {} resumes, "
                + "{} interviews, {} scorecards, {} summaries", applicantId, organizationId, userId, reason,
                counts.applications(), counts.resumes(), counts.interviews(), counts.scorecards(),
                counts.summaries());
        return new Erased(ErasureResponse.from(row), true);
    }

    @Transactional(readOnly = true)
    public ErasureResponse.Page erasures(UUID userId, UUID organizationId) {
        access.require(userId, organizationId, Permission.PRIVACY_MANAGE);
        return new ErasureResponse.Page(store.recentErasures(organizationId, PAGE_SIZE).stream()
                .map(ErasureResponse::from).toList());
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private RetentionPolicyResponse policyOf(UUID organizationId) {
        return store.findPolicy(organizationId)
                .map(p -> new RetentionPolicyResponse(p.applicationDays(), p.resumeDays(), false, p.version(),
                        p.updatedBy(), p.updatedAt()))
                .orElseGet(() -> new RetentionPolicyResponse(defaultApplicationDays, defaultResumeDays, true, null,
                        null, null));
    }

    private static void validate(RetentionPolicyRequest request) {
        List<FieldIssue> issues = new ArrayList<>();
        Integer applicationDays = request == null ? null : request.applicationDays();
        Integer resumeDays = request == null ? null : request.resumeDays();
        String range = "Enter a whole number of days from " + MIN_DAYS + " to " + MAX_DAYS + ".";
        boolean applicationOk = applicationDays != null && applicationDays >= MIN_DAYS && applicationDays <= MAX_DAYS;
        boolean resumeOk = resumeDays != null && resumeDays >= MIN_DAYS && resumeDays <= MAX_DAYS;
        if (!applicationOk) {
            issues.add(new FieldIssue("applicationDays", range));
        }
        if (!resumeOk) {
            issues.add(new FieldIssue("resumeDays", range));
        } else if (applicationOk && resumeDays > applicationDays) {
            issues.add(new FieldIssue("resumeDays",
                    "Resumes cannot be kept longer than the applications they belong to."));
        }
        if (request != null && request.version() != null && request.version() < 0) {
            issues.add(new FieldIssue("version", "Version must be the one you last read."));
        }
        if (!issues.isEmpty()) {
            throw new PrivacyValidationException(issues);
        }
    }

    private OffsetDateTime now() {
        // PostgreSQL keeps microseconds; trimming keeps responses equal to what is read back later.
        return OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }

    private static OffsetDateTime laterOf(OffsetDateTime a, OffsetDateTime b) {
        return Duration.between(a, b).isNegative() ? a : b;
    }
}
