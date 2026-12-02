package com.talentforge.api.document;

import com.talentforge.api.identity.AppUserDetails;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Recruiter access to the documents of one application. */
@RestController
@RequestMapping("/v1/organizations/{organizationId}/applications/{applicationId}/documents")
public class ApplicationDocumentController {

    private final ApplicationDocumentService service;

    public ApplicationDocumentController(ApplicationDocumentService service) {
        this.service = service;
    }

    @GetMapping
    public List<DocumentResponse> list(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId) {
        return service.list(user.getId(), organizationId, applicationId);
    }

    /**
     * Always an attachment with the stored (detected) type, nosniff and a
     * sandbox CSP, so an uploaded file is never rendered as part of the app.
     */
    @GetMapping("/{documentId}/content")
    public ResponseEntity<byte[]> content(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId, @PathVariable UUID documentId) {
        ApplicationDocument document = service.download(user.getId(), organizationId, applicationId, documentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(document.getContentType()))
                .contentLength(document.getSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(document.getFileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(document.getContent());
    }

    @DeleteMapping("/{documentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUserDetails user, @PathVariable UUID organizationId,
            @PathVariable UUID applicationId, @PathVariable UUID documentId) {
        service.delete(user.getId(), organizationId, applicationId, documentId);
    }
}
