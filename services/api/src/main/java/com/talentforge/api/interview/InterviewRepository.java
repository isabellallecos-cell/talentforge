package com.talentforge.api.interview;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InterviewRepository extends JpaRepository<Interview, UUID> {

    Optional<Interview> findByOrganizationIdAndId(UUID organizationId, UUID id);

    /** All interviews of one application, cancelled ones included, earliest first. */
    List<Interview> findByOrganizationIdAndApplicationIdOrderByStartsAtAscIdAsc(UUID organizationId,
            UUID applicationId);

    /** Scheduled interviews assigned to one user that have not ended yet, earliest first. */
    @Query("""
            select i from Interview i join i.interviewers r
            where i.organizationId = :organizationId and r.userId = :userId
              and i.status = com.talentforge.api.interview.InterviewStatus.SCHEDULED and i.endsAt > :now
            order by i.startsAt, i.id
            """)
    List<Interview> findUpcomingForInterviewer(@Param("organizationId") UUID organizationId,
            @Param("userId") UUID userId, @Param("now") OffsetDateTime now, Limit limit);

    /**
     * Scheduled interviews in this organization that share an interviewer with
     * {@code userIds} and overlap {@code [start, end)}. Back-to-back is fine.
     */
    @Query("""
            select distinct i from Interview i join i.interviewers r
            where i.organizationId = :organizationId and r.userId in :userIds
              and i.status = com.talentforge.api.interview.InterviewStatus.SCHEDULED
              and i.startsAt < :end and i.endsAt > :start
            """)
    List<Interview> findOverlappingForInterviewers(@Param("organizationId") UUID organizationId,
            @Param("userIds") Collection<UUID> userIds, @Param("start") OffsetDateTime start,
            @Param("end") OffsetDateTime end);

    /**
     * Scheduled interviews of the same applicant (any of their applications in
     * this organization) that overlap {@code [start, end)}.
     */
    @Query("""
            select i from Interview i, com.talentforge.api.application.Application a
            where a.organizationId = i.organizationId and a.id = i.applicationId
              and i.organizationId = :organizationId and a.applicantId = :applicantId
              and i.status = com.talentforge.api.interview.InterviewStatus.SCHEDULED
              and i.startsAt < :end and i.endsAt > :start
            """)
    List<Interview> findOverlappingForApplicant(@Param("organizationId") UUID organizationId,
            @Param("applicantId") UUID applicantId, @Param("start") OffsetDateTime start,
            @Param("end") OffsetDateTime end);
}
