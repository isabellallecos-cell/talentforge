package com.talentforge.api.interview;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.access.Permission;
import com.talentforge.api.access.RolePermissions;
import com.talentforge.api.application.Applicant;
import com.talentforge.api.application.ApplicantRepository;
import com.talentforge.api.application.Application;
import com.talentforge.api.application.ApplicationNotFoundException;
import com.talentforge.api.application.ApplicationRepository;
import com.talentforge.api.application.ApplicationStage;
import com.talentforge.api.identity.MembershipRepository;
import com.talentforge.api.identity.Role;
import com.talentforge.api.identity.UserAccount;
import com.talentforge.api.identity.UserAccountRepository;
import com.talentforge.api.interview.InterviewResponse.Cancellation;
import com.talentforge.api.interview.InterviewResponse.Candidate;
import com.talentforge.api.interview.InterviewTimes.Exact;
import com.talentforge.api.interview.InterviewTimes.Repeated;
import com.talentforge.api.interview.InterviewTimes.Skipped;
import com.talentforge.api.posting.JobPosting;
import com.talentforge.api.posting.JobPostingRepository;
import com.talentforge.api.requisition.PersonRef;
import com.talentforge.api.web.ApiError.FieldIssue;
import com.talentforge.api.web.InvalidParameterException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Interview scheduling. Recruiters and admins ({@code candidates:manage})
 * schedule and cancel; everyone with {@code candidates:view} reads an
 * application's interviews; assigned interviewers see their own interviews
 * ({@code interviews:view-assigned}) and nothing else. Logs carry IDs only —
 * never names, titles, locations or reasons.
 */
@Service
public class InterviewService {

    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);

    /** Stages in which an interview can be scheduled. */
    static final Set<ApplicationStage> SCHEDULABLE =
            EnumSet.of(ApplicationStage.SCREENING, ApplicationStage.INTERVIEW, ApplicationStage.OFFER);

    /** How far ahead an interview can be planned. */
    static final Duration MAX_LEAD = Duration.ofDays(365);

    static final int UPCOMING_LIMIT = 200;
    static final int MAX_RECENT_DAYS = 30;

    private final OrganizationAccess access;
    private final InterviewRepository interviews;
    private final ApplicationRepository applications;
    private final ApplicantRepository applicants;
    private final JobPostingRepository postings;
    private final MembershipRepository memberships;
    private final UserAccountRepository users;
    private final SchedulingLocks locks;
    private final Clock clock;

    public InterviewService(OrganizationAccess access, InterviewRepository interviews,
            ApplicationRepository applications, ApplicantRepository applicants, JobPostingRepository postings,
            MembershipRepository memberships, UserAccountRepository users, SchedulingLocks locks, Clock clock) {
        this.access = access;
        this.interviews = interviews;
        this.applications = applications;
        this.applicants = applicants;
        this.postings = postings;
        this.memberships = memberships;
        this.users = users;
        this.locks = locks;
        this.clock = clock;
    }

    @Transactional
    public InterviewResponse schedule(UUID userId, UUID organizationId, UUID applicationId,
            ScheduleInterviewRequest request) {
        access.require(userId, organizationId, Permission.CANDIDATES_MANAGE);
        Application application = applications.findByOrganizationIdAndId(organizationId, applicationId)
                .orElseThrow(ApplicationNotFoundException::new);
        OffsetDateTime now = now();
        Validated v = validate(organizationId, request, now);
        if (!SCHEDULABLE.contains(application.getStage())) {
            throw InterviewConflictException.applicationNotSchedulable(application.getStage().dbValue());
        }
        // Held until commit: a concurrent booking of the same people waits here and then sees this one.
        locks.lock(organizationId, v.interviewerIds(), application.getApplicantId());
        List<SchedulingConflict> conflicts = conflicts(organizationId, application.getApplicantId(), v);
        if (!conflicts.isEmpty()) {
            log.info("interview for application {} refused: {} scheduling conflict(s), user {} in organization {}",
                    applicationId, conflicts.size(), userId, organizationId);
            throw new SchedulingConflictException(conflicts);
        }
        Interview interview = interviews.save(new Interview(organizationId, applicationId, v.title(), v.format(),
                v.location(), v.startsAt(), v.endsAt(), v.zone().getId(), v.interviewerIds(), userId, now));
        log.info("interview {} scheduled for application {} with {} interviewer(s) by user {} in organization {}",
                interview.getId(), applicationId, v.interviewerIds().size(), userId, organizationId);
        return toResponses(List.of(interview)).get(0);
    }

    @Transactional(readOnly = true)
    public List<InterviewResponse> forApplication(UUID userId, UUID organizationId, UUID applicationId) {
        access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        if (!applications.existsByOrganizationIdAndId(organizationId, applicationId)) {
            throw new ApplicationNotFoundException();
        }
        return toResponses(
                interviews.findByOrganizationIdAndApplicationIdOrderByStartsAtAscIdAsc(organizationId, applicationId));
    }

    /**
     * The caller's scheduled interviews that have not ended, plus those that
     * ended within the last {@code recentDays} days (0–{@value #MAX_RECENT_DAYS}),
     * so interviewers can still reach them to write feedback.
     */
    @Transactional(readOnly = true)
    public List<InterviewResponse> upcomingForMe(UUID userId, UUID organizationId, int recentDays) {
        if (recentDays < 0 || recentDays > MAX_RECENT_DAYS) {
            throw new InvalidParameterException("recentDays",
                    "Parameter 'recentDays' must be between 0 and " + MAX_RECENT_DAYS + ".");
        }
        access.require(userId, organizationId, Permission.INTERVIEWS_VIEW_ASSIGNED);
        return toResponses(interviews.findUpcomingForInterviewer(organizationId, userId,
                now().minusDays(recentDays), Limit.of(UPCOMING_LIMIT)));
    }

    @Transactional(readOnly = true)
    public InterviewResponse get(UUID userId, UUID organizationId, UUID interviewId) {
        Role role = access.roleIn(userId, organizationId);
        Interview interview = interviews.findByOrganizationIdAndId(organizationId, interviewId)
                .orElseThrow(InterviewNotFoundException::new);
        boolean staff = RolePermissions.allows(role, Permission.CANDIDATES_VIEW);
        boolean assigned = RolePermissions.allows(role, Permission.INTERVIEWS_VIEW_ASSIGNED)
                && interview.isAssigned(userId);
        if (!staff && !assigned) {
            // Same answer as an unknown interview, so IDs cannot be probed.
            log.info("interview {} hidden from user {} with role {} in organization {}", interviewId, userId,
                    role.dbValue(), organizationId);
            throw new InterviewNotFoundException();
        }
        return toResponses(List.of(interview)).get(0);
    }

    @Transactional
    public InterviewResponse cancel(UUID userId, UUID organizationId, UUID interviewId,
            CancelInterviewRequest request) {
        access.require(userId, organizationId, Permission.CANDIDATES_MANAGE);
        Interview interview = interviews.findByOrganizationIdAndId(organizationId, interviewId)
                .orElseThrow(InterviewNotFoundException::new);
        if (!interview.getVersion().equals(request.version())) {
            throw InterviewConflictException.staleVersion();
        }
        if (interview.getStatus() != InterviewStatus.SCHEDULED) {
            throw InterviewConflictException.notScheduled();
        }
        interview.cancel(userId, request.reason().strip(), now());
        try {
            interview = interviews.saveAndFlush(interview);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw InterviewConflictException.staleVersion();
        }
        log.info("interview {} cancelled by user {} in organization {}", interviewId, userId, organizationId);
        return toResponses(List.of(interview)).get(0);
    }

    /**
     * Interviewer clashes first (by interviewer name, then time), then the
     * candidate's. Intervals are half-open, so back-to-back interviews pass.
     */
    private List<SchedulingConflict> conflicts(UUID organizationId, UUID applicantId, Validated v) {
        List<Interview> busyInterviewers = interviews.findOverlappingForInterviewers(organizationId,
                v.interviewerIds(), v.startsAt(), v.endsAt());
        List<Interview> busyCandidate = interviews.findOverlappingForApplicant(organizationId, applicantId,
                v.startsAt(), v.endsAt());
        if (busyInterviewers.isEmpty() && busyCandidate.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> names = users.findAllById(v.interviewerIds()).stream()
                .collect(Collectors.toMap(UserAccount::getId, UserAccount::getDisplayName, (a, b) -> a));
        List<SchedulingConflict> interviewerClashes = new ArrayList<>();
        for (Interview other : busyInterviewers) {
            for (InterviewerRef ref : other.getInterviewers()) {
                if (v.interviewerIds().contains(ref.getUserId())) {
                    interviewerClashes.add(clash(SchedulingConflict.INTERVIEWER_BUSY,
                            new PersonRef(ref.getUserId(), names.get(ref.getUserId())), other, v.zone()));
                }
            }
        }
        interviewerClashes.sort(Comparator
                .comparing((SchedulingConflict c) -> c.person().displayName() == null ? "" : c.person().displayName(),
                        String.CASE_INSENSITIVE_ORDER)
                .thenComparing(c -> c.person().id())
                .thenComparing(SchedulingConflict::startsAt)
                .thenComparing(SchedulingConflict::interviewId));
        List<SchedulingConflict> result = new ArrayList<>(interviewerClashes);
        busyCandidate.stream()
                .sorted(Comparator.comparing(Interview::getStartsAt).thenComparing(Interview::getId))
                .forEach(other -> result.add(clash(SchedulingConflict.CANDIDATE_BUSY, null, other, v.zone())));
        return result;
    }

    private static SchedulingConflict clash(String reason, PersonRef person, Interview other, ZoneId zone) {
        return new SchedulingConflict(reason, person, other.getId(),
                other.getStartsAt().withOffsetSameInstant(ZoneOffset.UTC),
                other.getEndsAt().withOffsetSameInstant(ZoneOffset.UTC),
                other.getStartsAt().atZoneSameInstant(zone).toLocalDateTime(),
                other.getEndsAt().atZoneSameInstant(zone).toLocalDateTime());
    }

    private record Validated(String title, InterviewFormat format, String location, ZoneId zone,
            OffsetDateTime startsAt, OffsetDateTime endsAt, Set<UUID> interviewerIds) {
    }

    private Validated validate(UUID organizationId, ScheduleInterviewRequest request, OffsetDateTime now) {
        List<FieldIssue> issues = new ArrayList<>();
        String title = request.title().strip();
        String location = blankToNull(request.location());
        Optional<InterviewFormat> format = InterviewFormat.parse(request.format());
        if (format.isEmpty()) {
            issues.add(new FieldIssue("format", "must be one of video, phone, onsite"));
        } else if (format.get() == InterviewFormat.ONSITE && location == null) {
            issues.add(new FieldIssue("location", "an on-site interview needs a location"));
        }

        Optional<ZoneId> zone = InterviewTimes.zone(request.timeZone());
        if (zone.isEmpty()) {
            issues.add(new FieldIssue("timeZone", "must be an IANA time zone such as Europe/Madrid"));
        }
        Optional<LocalDateTime> local = InterviewTimes.localTime(request.startsAt());
        if (local.isEmpty()) {
            issues.add(new FieldIssue("startsAt",
                    "must be a local date and time without offset, such as 2026-12-10T14:30"));
        }
        OffsetDateTime startsAt = null;
        if (zone.isPresent() && local.isPresent()) {
            switch (InterviewTimes.place(local.get(), zone.get())) {
                case Exact exact -> startsAt = exact.at().toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
                case Skipped skipped -> issues.add(new FieldIssue("startsAt", "does not exist in "
                        + zone.get().getId() + " because the clocks go forward; the next valid time is "
                        + skipped.nextValid().toLocalDateTime()));
                case Repeated repeated -> issues.add(new FieldIssue("startsAt", "happens twice in "
                        + zone.get().getId() + " because the clocks go back (" + repeated.earlier() + " and "
                        + repeated.later() + "); choose a time outside the change"));
            }
        }
        if (startsAt != null) {
            if (!startsAt.isAfter(now)) {
                issues.add(new FieldIssue("startsAt", "must be in the future"));
            } else if (startsAt.isAfter(now.plus(MAX_LEAD))) {
                issues.add(new FieldIssue("startsAt", "must be within the next 365 days"));
            }
        }

        Set<UUID> interviewerIds = new LinkedHashSet<>(request.interviewerIds());
        if (interviewerIds.size() != request.interviewerIds().size()) {
            issues.add(new FieldIssue("interviewerIds", "must not list the same person twice"));
        } else {
            List<UUID> outsiders = interviewerIds.stream()
                    .filter(id -> memberships.findRole(organizationId, id).isEmpty())
                    .toList();
            if (!outsiders.isEmpty()) {
                issues.add(new FieldIssue("interviewerIds",
                        "must be members of this organization (not found: " + outsiders.size() + ")"));
            }
        }

        if (!issues.isEmpty()) {
            issues.sort(Comparator.comparing(FieldIssue::field));
            throw new InterviewValidationException(issues);
        }
        // An 8-hour interview across a clock change still lasts 8 real hours.
        OffsetDateTime endsAt = startsAt.plusMinutes(request.durationMinutes());
        return new Validated(title, format.get(), location, zone.get(), startsAt, endsAt, interviewerIds);
    }

    private List<InterviewResponse> toResponses(List<Interview> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, Application> apps = byId(applications.findAllById(ids(found, Interview::getApplicationId)),
                Application::getId);
        Map<UUID, Applicant> people = byId(applicants.findAllById(
                apps.values().stream().map(Application::getApplicantId).collect(Collectors.toSet())),
                Applicant::getId);
        Map<UUID, JobPosting> jobs = byId(postings.findAllById(
                apps.values().stream().map(Application::getJobPostingId).collect(Collectors.toSet())),
                JobPosting::getId);
        Set<UUID> userIds = new HashSet<>();
        for (Interview i : found) {
            userIds.add(i.getCreatedBy());
            if (i.getCancelledBy() != null) {
                userIds.add(i.getCancelledBy());
            }
            i.getInterviewers().forEach(ref -> userIds.add(ref.getUserId()));
        }
        Map<UUID, String> names = users.findAllById(userIds).stream()
                .collect(Collectors.toMap(UserAccount::getId, UserAccount::getDisplayName, (a, b) -> a));
        Function<UUID, PersonRef> person = id -> id == null ? null : new PersonRef(id, names.get(id));

        return found.stream().map(i -> {
            Application app = apps.get(i.getApplicationId());
            Applicant applicant = app == null ? null : people.get(app.getApplicantId());
            JobPosting job = app == null ? null : jobs.get(app.getJobPostingId());
            ZoneId zone = ZoneId.of(i.getTimeZone());
            ZonedDateTime start = i.getStartsAt().atZoneSameInstant(zone);
            ZonedDateTime end = i.getEndsAt().atZoneSameInstant(zone);
            List<PersonRef> interviewers = i.getInterviewers().stream()
                    .map(ref -> person.apply(ref.getUserId()))
                    .sorted(Comparator.comparing((PersonRef p) -> p.displayName() == null ? "" : p.displayName(),
                            String.CASE_INSENSITIVE_ORDER).thenComparing(PersonRef::id))
                    .toList();
            Cancellation cancellation = i.getStatus() == InterviewStatus.CANCELLED
                    ? new Cancellation(i.getCancelReason(), person.apply(i.getCancelledBy()), i.getCancelledAt())
                    : null;
            return new InterviewResponse(i.getId(),
                    new Candidate(i.getApplicationId(), applicant == null ? null : applicant.getFullName()),
                    job == null ? null : job.getTitle(), i.getTitle(), i.getFormat().dbValue(), i.getLocation(),
                    i.getStartsAt().withOffsetSameInstant(ZoneOffset.UTC),
                    i.getEndsAt().withOffsetSameInstant(ZoneOffset.UTC), i.getTimeZone(),
                    start.toLocalDateTime(), end.toLocalDateTime(),
                    Duration.between(i.getStartsAt(), i.getEndsAt()).toMinutes(), i.getStatus().dbValue(),
                    interviewers, person.apply(i.getCreatedBy()), i.getCreatedAt(), cancellation, i.getVersion());
        }).toList();
    }

    private static Set<UUID> ids(Collection<Interview> found, Function<Interview, UUID> key) {
        return found.stream().map(key).collect(Collectors.toSet());
    }

    private static <T> Map<UUID, T> byId(List<T> rows, Function<T, UUID> id) {
        return rows.stream().collect(Collectors.toMap(id, Function.identity(), (a, b) -> a));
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
