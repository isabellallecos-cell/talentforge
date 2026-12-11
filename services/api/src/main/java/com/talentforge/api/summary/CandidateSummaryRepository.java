package com.talentforge.api.summary;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CandidateSummaryRepository extends JpaRepository<CandidateSummary, UUID> {

    Optional<CandidateSummary> findByOrganizationIdAndApplicationIdAndEvidenceSha256AndModelNameAndModelVersionAndPromptVersion(
            UUID organizationId, UUID applicationId, String evidenceSha256, String modelName, String modelVersion,
            String promptVersion);

    Optional<CandidateSummary> findByOrganizationIdAndApplicationIdAndId(UUID organizationId, UUID applicationId,
            UUID id);

    /** The summary with its row locked for a review decision (concurrent reviewers wait, then see the result). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s from CandidateSummary s
            where s.organizationId = :organizationId and s.applicationId = :applicationId and s.id = :id
            """)
    Optional<CandidateSummary> findForReview(@Param("organizationId") UUID organizationId,
            @Param("applicationId") UUID applicationId, @Param("id") UUID id);

    List<CandidateSummary> findByOrganizationIdAndApplicationIdOrderByCreatedAtDescIdDesc(UUID organizationId,
            UUID applicationId, Limit limit);

    /** Tokens used by this organization's drafts created at or after {@code since}. */
    @Query("""
            select coalesce(sum(s.inputTokens + s.outputTokens), 0) from CandidateSummary s
            where s.organizationId = :organizationId and s.createdAt >= :since
            """)
    long tokensUsedSince(@Param("organizationId") UUID organizationId, @Param("since") OffsetDateTime since);
}
