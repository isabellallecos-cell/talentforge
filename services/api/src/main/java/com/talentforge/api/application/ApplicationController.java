package com.talentforge.api.application;

import com.talentforge.api.identity.AppUserDetails;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Recruiter access to one application and its hiring stage. */
@RestController
@RequestMapping("/v1/organizations/{organizationId}/applications/{applicationId}")
public class ApplicationController {

    private final ApplicationService service;

    public ApplicationController(ApplicationService service) {
        this.service = service;
    }

    @GetMapping
    public ApplicationResponse get(@AuthenticationPrincipal AppUserDetails user, @PathVariable UUID organizationId,
            @PathVariable UUID applicationId) {
        return service.get(user.getId(), organizationId, applicationId);
    }

    @PostMapping("/stage")
    public ApplicationResponse changeStage(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId,
            @Valid @RequestBody StageChangeRequest request) {
        return service.changeStage(user.getId(), organizationId, applicationId, request);
    }

    @GetMapping("/stage-transitions")
    public List<StageTransitionResponse> history(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId) {
        return service.history(user.getId(), organizationId, applicationId);
    }
}
