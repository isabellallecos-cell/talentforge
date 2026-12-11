package com.talentforge.api.privacy;

import com.talentforge.api.identity.AppUserDetails;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Retention periods, retention runs and applicant erasure; admins only ({@code privacy:manage}). */
@RestController
public class PrivacyController {

    private static final String BASE = "/v1/organizations/{organizationId}";

    private final PrivacyService service;

    public PrivacyController(PrivacyService service) {
        this.service = service;
    }

    @GetMapping(BASE + "/privacy/retention-policy")
    public RetentionPolicyResponse policy(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId) {
        return service.policy(user.getId(), organizationId);
    }

    @PutMapping(BASE + "/privacy/retention-policy")
    public RetentionPolicyResponse updatePolicy(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @RequestBody RetentionPolicyRequest request) {
        return service.updatePolicy(user.getId(), organizationId, request);
    }

    @PostMapping(BASE + "/privacy/retention-runs")
    public ResponseEntity<RetentionRunResponse> run(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @RequestBody(required = false) RetentionRunRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.runNow(user.getId(), organizationId, request));
    }

    @GetMapping(BASE + "/privacy/retention-runs")
    public RetentionRunResponse.Page runs(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId) {
        return service.runs(user.getId(), organizationId);
    }

    /** 201 when the applicant is erased now; 200 with {@code Idempotent-Replayed: true} if already erased. */
    @PostMapping(BASE + "/applicants/{applicantId}/erasure")
    public ResponseEntity<ErasureResponse> erase(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicantId,
            @RequestBody(required = false) ErasureRequest request) {
        PrivacyService.Erased result = service.erase(user.getId(), organizationId, applicantId, request);
        if (result.created()) {
            return ResponseEntity.status(HttpStatus.CREATED).body(result.erasure());
        }
        return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(result.erasure());
    }

    @GetMapping(BASE + "/privacy/erasures")
    public ErasureResponse.Page erasures(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId) {
        return service.erasures(user.getId(), organizationId);
    }
}
