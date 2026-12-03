package com.talentforge.api.interview;

import java.time.OffsetDateTime;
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
}
