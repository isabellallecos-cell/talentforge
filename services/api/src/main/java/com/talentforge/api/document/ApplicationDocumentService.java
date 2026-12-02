package com.talentforge.api.document;

import com.talentforge.api.access.OrganizationAccess;
import com.talentforge.api.access.Permission;
import com.talentforge.api.application.ApplicationRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application documents. Applicants attach a resume through the careers site
 * ({@link #attachResume}); recruiters list and download with
 * {@code candidates:view} and delete with {@code candidates:manage}. Logs carry
 * IDs, type and size only — never file names or contents.
 */
@Service
public class ApplicationDocumentService {

    private static final Logger log = LoggerFactory.getLogger(ApplicationDocumentService.class);

    private final OrganizationAccess access;
    private final ApplicationRepository applications;
    private final ApplicationDocumentRepository documents;

    public ApplicationDocumentService(OrganizationAccess access, ApplicationRepository applications,
            ApplicationDocumentRepository documents) {
        this.access = access;
        this.applications = applications;
        this.documents = documents;
    }

    /** Stores a validated resume for a just-created application; runs in the caller's transaction. */
    @Transactional
    public void attachResume(UUID organizationId, UUID applicationId, ValidatedResume resume, OffsetDateTime now) {
        UUID id = UUID.randomUUID();
        documents.save(ApplicationDocument.resume(id, organizationId, applicationId, resume, now));
        log.info("resume {} stored for application {} in organization {} ({}, {} bytes)", id, applicationId,
                organizationId, resume.type().extension(), resume.content().length);
    }

    @Transactional(readOnly = true)
    public List<DocumentResponse> list(UUID userId, UUID organizationId, UUID applicationId) {
        access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        requireApplication(organizationId, applicationId);
        return documents.findSummaries(organizationId, applicationId).stream().map(DocumentResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public ApplicationDocument download(UUID userId, UUID organizationId, UUID applicationId, UUID documentId) {
        access.require(userId, organizationId, Permission.CANDIDATES_VIEW);
        ApplicationDocument document = documents
                .findByOrganizationIdAndApplicationIdAndId(organizationId, applicationId, documentId)
                .orElseThrow(DocumentNotFoundException::new);
        log.info("document {} of application {} downloaded by user {}", documentId, applicationId, userId);
        return document;
    }

    @Transactional
    public void delete(UUID userId, UUID organizationId, UUID applicationId, UUID documentId) {
        access.require(userId, organizationId, Permission.CANDIDATES_MANAGE);
        if (documents.deleteScoped(organizationId, applicationId, documentId) != 1) {
            throw new DocumentNotFoundException();
        }
        log.info("document {} of application {} deleted by user {}", documentId, applicationId, userId);
    }

    private void requireApplication(UUID organizationId, UUID applicationId) {
        if (!applications.existsByOrganizationIdAndId(organizationId, applicationId)) {
            throw new DocumentNotFoundException();
        }
    }
}
