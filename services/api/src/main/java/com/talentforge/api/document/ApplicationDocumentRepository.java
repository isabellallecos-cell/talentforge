package com.talentforge.api.document;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ApplicationDocumentRepository extends JpaRepository<ApplicationDocument, UUID> {

    /** Metadata only; the file bytes stay in the database. */
    @Query("""
            select d.id as id, d.kind as kind, d.fileName as fileName, d.contentType as contentType,
                   d.sizeBytes as sizeBytes, d.sha256 as sha256, d.uploadedAt as uploadedAt
            from ApplicationDocument d
            where d.organizationId = :organizationId and d.applicationId = :applicationId
            order by d.uploadedAt, d.id
            """)
    List<Summary> findSummaries(@Param("organizationId") UUID organizationId,
            @Param("applicationId") UUID applicationId);

    Optional<ApplicationDocument> findByOrganizationIdAndApplicationIdAndId(UUID organizationId,
            UUID applicationId, UUID id);

    /** Returns 1 if the document existed in this organization and application. */
    @Modifying
    @Query("""
            delete from ApplicationDocument d
            where d.organizationId = :organizationId and d.applicationId = :applicationId and d.id = :id
            """)
    int deleteScoped(@Param("organizationId") UUID organizationId, @Param("applicationId") UUID applicationId,
            @Param("id") UUID id);

    interface Summary {
        UUID getId();

        String getKind();

        String getFileName();

        String getContentType();

        int getSizeBytes();

        String getSha256();

        OffsetDateTime getUploadedAt();
    }
}
