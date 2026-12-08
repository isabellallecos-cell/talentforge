package com.talentforge.api.scorecard;

import com.talentforge.api.identity.AppUserDetails;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Interviewers write their own scorecards; staff read the submitted ones per application. */
@RestController
public class ScorecardController {

    private final ScorecardService service;

    public ScorecardController(ScorecardService service) {
        this.service = service;
    }

    @GetMapping("/v1/scorecard-template")
    public ScorecardTemplateResponse template() {
        return ScorecardService.template();
    }

    @GetMapping("/v1/organizations/{organizationId}/interviews/{interviewId}/scorecards/mine")
    public ScorecardResponse mine(@AuthenticationPrincipal AppUserDetails user, @PathVariable UUID organizationId,
            @PathVariable UUID interviewId) {
        return service.mine(user.getId(), organizationId, interviewId);
    }

    @PutMapping("/v1/organizations/{organizationId}/interviews/{interviewId}/scorecards/mine")
    public ScorecardResponse saveDraft(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID interviewId,
            @Valid @RequestBody SaveScorecardRequest request) {
        return service.saveDraft(user.getId(), organizationId, interviewId, request);
    }

    @PostMapping("/v1/organizations/{organizationId}/interviews/{interviewId}/scorecards/mine/submit")
    public ScorecardResponse submit(@AuthenticationPrincipal AppUserDetails user, @PathVariable UUID organizationId,
            @PathVariable UUID interviewId, @Valid @RequestBody SubmitScorecardRequest request) {
        return service.submit(user.getId(), organizationId, interviewId, request);
    }

    @GetMapping("/v1/organizations/{organizationId}/applications/{applicationId}/scorecards")
    public ApplicationScorecardsResponse forApplication(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId) {
        return service.forApplication(user.getId(), organizationId, applicationId);
    }
}
