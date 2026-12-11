package com.talentforge.api.summary;

import com.talentforge.api.identity.AppUserDetails;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Draft summaries of an application's interview feedback, with citations. */
@RestController
public class CandidateSummaryController {

    private static final String BASE = "/v1/organizations/{organizationId}/applications/{applicationId}/summaries";

    private final CandidateSummaryService service;

    public CandidateSummaryController(CandidateSummaryService service) {
        this.service = service;
    }

    /** 201 for a new draft; 200 with {@code Idempotent-Replayed: true} when the same evidence was summarized. */
    @PostMapping(BASE)
    public ResponseEntity<CandidateSummaryResponse> generate(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId) {
        CandidateSummaryService.Generated result = service.generate(user.getId(), organizationId, applicationId);
        if (result.created()) {
            return ResponseEntity.status(HttpStatus.CREATED).body(result.summary());
        }
        return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(result.summary());
    }

    @GetMapping(BASE)
    public CandidateSummaryResponse.Page list(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId) {
        return service.list(user.getId(), organizationId, applicationId);
    }

    @GetMapping(BASE + "/{summaryId}")
    public CandidateSummaryResponse get(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId, @PathVariable UUID summaryId) {
        return service.get(user.getId(), organizationId, applicationId, summaryId);
    }
}
