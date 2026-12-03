package com.talentforge.api.application;

import com.talentforge.api.identity.AppUserDetails;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Applications to one posting, grouped by stage for the pipeline board. */
@RestController
@RequestMapping("/v1/organizations/{organizationId}/jobs/{postingId}/applications")
public class PipelineBoardController {

    private final PipelineBoardService service;

    public PipelineBoardController(PipelineBoardService service) {
        this.service = service;
    }

    @GetMapping
    public PipelineBoardResponse board(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID postingId,
            @RequestParam(required = false) String stage) {
        return service.board(user.getId(), organizationId, postingId, stage);
    }
}
