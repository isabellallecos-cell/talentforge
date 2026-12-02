package com.talentforge.api.careers;

import com.talentforge.api.document.ResumeValidator;
import com.talentforge.api.document.ValidatedResume;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Public careers site. No sign-in; writes still need the CSRF token from
 * {@code GET /v1/auth/csrf}.
 */
@RestController
@RequestMapping("/v1/public/organizations/{slug}/jobs")
public class CareersController {

    private final CareersService service;

    public CareersController(CareersService service) {
        this.service = service;
    }

    @GetMapping
    public PublicJobList list(@PathVariable String slug) {
        return service.openJobs(slug);
    }

    @GetMapping("/{postingId}")
    public PublicJob get(@PathVariable String slug, @PathVariable UUID postingId) {
        return service.openJob(slug, postingId);
    }

    /** 202 for a first and a repeated application alike. */
    @PostMapping(path = "/{postingId}/applications", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApplicationReceipt apply(@PathVariable String slug, @PathVariable UUID postingId,
            @Valid @RequestBody ApplicationRequest request) {
        return service.apply(slug, postingId, request, Optional.empty());
    }

    /**
     * The same application as multipart: an {@code application} JSON part and
     * an optional {@code resume} file part. The resume is checked before
     * anything is stored.
     */
    @PostMapping(path = "/{postingId}/applications", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApplicationReceipt applyWithResume(@PathVariable String slug, @PathVariable UUID postingId,
            @Valid @RequestPart("application") ApplicationRequest request,
            @RequestPart(name = "resume", required = false) MultipartFile resume) {
        return service.apply(slug, postingId, request, validated(resume));
    }

    private static Optional<ValidatedResume> validated(MultipartFile resume) {
        if (resume == null) {
            return Optional.empty();
        }
        String name = resume.getOriginalFilename();
        if (resume.isEmpty() && (name == null || name.isBlank())) {
            // An empty file input submitted by a plain HTML form: no resume.
            return Optional.empty();
        }
        ResumeValidator.checkSize(resume.getSize());
        try {
            return Optional.of(ResumeValidator.validate(name, resume.getBytes()));
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the uploaded resume", e);
        }
    }
}
