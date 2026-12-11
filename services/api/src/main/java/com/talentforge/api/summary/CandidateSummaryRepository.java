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

    /**
     * Tokens used by this organization's drafts created at or after {@code since}, including drafts that
     * were erased with their applicant since then (applicant_erasures keeps that count).
     */
    @Query(nativeQuery = true, value = """
            select coalesce((select sum(s.input_tokens + s.output_tokens) from candidate_summaries s
                              where s.organization_id = :organizationId and s.created_at >= :since), 0)
                 + coalesce((select sum(e.summary_tokens_today) from applicant_erasures e
                              where e.organization_id = :organizationId and e.erased_at >= :since), 0)
            """)
    long tokensUsedSince(@Param("organizationId") UUID organizationId, @Param("since") OffsetDateTime since);
}
