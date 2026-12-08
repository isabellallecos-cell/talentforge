package com.talentforge.api.interview;

import com.talentforge.api.identity.AppUserDetails;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Scheduling, listing and cancelling interviews inside one organization. */
@RestController
@RequestMapping("/v1/organizations/{organizationId}")
public class InterviewController {

    private final InterviewService service;

    public InterviewController(InterviewService service) {
        this.service = service;
    }

    @PostMapping("/applications/{applicationId}/interviews")
    @ResponseStatus(HttpStatus.CREATED)
    public InterviewResponse schedule(@AuthenticationPrincipal AppUserDetails user, @PathVariable UUID organizationId,
            @PathVariable UUID applicationId, @Valid @RequestBody ScheduleInterviewRequest request) {
        return service.schedule(user.getId(), organizationId, applicationId, request);
    }

    @GetMapping("/applications/{applicationId}/interviews")
    public List<InterviewResponse> forApplication(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @PathVariable UUID applicationId) {
        return service.forApplication(user.getId(), organizationId, applicationId);
    }

    @GetMapping("/interviews/mine")
    public List<InterviewResponse> mine(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId, @RequestParam(defaultValue = "0") int recentDays) {
        return service.upcomingForMe(user.getId(), organizationId, recentDays);
    }

    @GetMapping("/interviews/{interviewId}")
    public InterviewResponse get(@AuthenticationPrincipal AppUserDetails user, @PathVariable UUID organizationId,
            @PathVariable UUID interviewId) {
        return service.get(user.getId(), organizationId, interviewId);
    }

    @PostMapping("/interviews/{interviewId}/cancel")
    public InterviewResponse cancel(@AuthenticationPrincipal AppUserDetails user, @PathVariable UUID organizationId,
            @PathVariable UUID interviewId, @Valid @RequestBody CancelInterviewRequest request) {
        return service.cancel(user.getId(), organizationId, interviewId, request);
    }
}
