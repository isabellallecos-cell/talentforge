package com.talentforge.api.report;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.access.Permission;
import com.talentforge.api.posting.JobPosting;
import com.talentforge.api.posting.JobPostingRepository;
import com.talentforge.api.posting.PostingNotFoundException;
import com.talentforge.api.report.FunnelQueries.CohortApplication;
import com.talentforge.api.report.FunnelReportResponse.PostingSummary;
import com.talentforge.api.report.FunnelReportResponse.Range;
import com.talentforge.api.web.InvalidParameterException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recruiting funnel for one organization, optionally one posting. Needs
 * {@code candidates:view}. The range is inclusive UTC dates, at most
 * {@value #MAX_RANGE_DAYS} days; without dates it is the last
 * {@value #DEFAULT_RANGE_DAYS} days up to today.
 */
@Service
public class FunnelReportService {

    static final int DEFAULT_RANGE_DAYS = 90;
    static final int MAX_RANGE_DAYS = 366;
    /** Larger cohorts are refused rather than loaded; ask for a shorter range. */
    static final int MAX_APPLICATIONS = 50_000;

    private final OrganizationAccess access;
    private final JobPostingRepository postings;
    private final FunnelQueries queries;
    private final Clock clock;

    public FunnelReportService(OrganizationAccess access, JobPostingRepository postings, FunnelQueries queries,
            Clock clock) {
        this.access = access;
        this.postings = postings;
        this.queries = queries;
        this.clock = clock;
    }

    // Repeatable read: both queries see the same snapshot, so a stage move
    // between them cannot make the counts disagree.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FunnelReportResponse funnel(UUID userId, UUID organizationId, UUID postingId, LocalDate from,
            LocalDate to) {
        access.require(userId, organizationId, Permission.CANDIDATES_VIEW);

        OffsetDateTime now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        LocalDate end = to != null ? to : now.toLocalDate();
        LocalDate start = from != null ? from : end.minusDays(DEFAULT_RANGE_DAYS - 1);
        if (start.isAfter(end)) {
            throw new InvalidParameterException("from", "Parameter 'from' must not be after 'to'.");
        }
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_RANGE_DAYS) {
            throw new InvalidParameterException("from",
                    "The range from 'from' to 'to' must cover at most " + MAX_RANGE_DAYS + " days.");
        }

        PostingSummary posting = null;
        if (postingId != null) {
            JobPosting found = postings.findByOrganizationIdAndId(organizationId, postingId)
                    .orElseThrow(() -> new PostingNotFoundException(postingId));
            posting = new PostingSummary(found.getId(), found.getTitle());
        }

        OffsetDateTime fromInstant = start.atStartOfDay().atOffset(ZoneOffset.UTC);
        OffsetDateTime toInstant = end.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC);
        List<CohortApplication> cohort = queries.cohort(organizationId, postingId, fromInstant, toInstant,
                MAX_APPLICATIONS + 1);
        if (cohort.size() > MAX_APPLICATIONS) {
            throw new InvalidParameterException("from", "More than " + MAX_APPLICATIONS
                    + " applications were submitted in this range; choose a shorter range or one posting.");
        }
        FunnelCalculator.Result result = FunnelCalculator.compute(cohort,
                queries.firstReaches(organizationId, postingId, fromInstant, toInstant));
        return new FunnelReportResponse(new Range(start, end, "UTC"), posting, result.applications(),
                result.funnel(), result.currentStages(), result.exits(), now);
    }
}
