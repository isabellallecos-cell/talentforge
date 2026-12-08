package com.talentforge.api.report;

import com.talentforge.api.identity.AppUserDetails;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Recruiting reports. Aggregates only; nothing here names an applicant. */
@RestController
@RequestMapping("/v1/organizations/{organizationId}/reports")
public class FunnelReportController {

    private final FunnelReportService service;

    public FunnelReportController(FunnelReportService service) {
        this.service = service;
    }

    @GetMapping("/funnel")
    public FunnelReportResponse funnel(@AuthenticationPrincipal AppUserDetails user,
            @PathVariable UUID organizationId,
            @RequestParam(required = false) UUID postingId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.funnel(user.getId(), organizationId, postingId, from, to);
    }
}
