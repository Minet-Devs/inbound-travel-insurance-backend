package com.travel.insurance.minet;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives claims and pre-authorizations Minet creates for its members on INBOUND schemes, and Minet's
 * pre-authorization status changes. Authenticated like the claim-status webhook (Bearer JWT, ADMIN).
 *
 * <p>Answers: 200 with our id (also for a re-send, with {@code created = false}); 422 when the record cannot be
 * matched here (passport, provider, benefit) so Minet records the reason and retries later; 400 for a
 * malformed body.
 */
@RestController
@RequestMapping("/api/v1/webhooks/minet")
@RequiredArgsConstructor
public class MinetInboundRecordController {

    private final MinetInboundRecordService minetInboundRecordService;

    @PostMapping("/claims")
    @PreAuthorize("hasRole('ADMIN')")
    public MinetInboundRecordRequests.ImportResponse importClaim(
            @Valid @RequestBody MinetInboundRecordRequests.Claim request) {
        return minetInboundRecordService.importClaim(request);
    }

    @PostMapping("/preauths")
    @PreAuthorize("hasRole('ADMIN')")
    public MinetInboundRecordRequests.ImportResponse importPreauth(
            @Valid @RequestBody MinetInboundRecordRequests.Preauth request) {
        return minetInboundRecordService.importPreauth(request);
    }

    @PostMapping("/preauth-status")
    @PreAuthorize("hasRole('ADMIN')")
    public MinetInboundRecordRequests.PreauthStatusUpdateResponse preauthStatus(
            @RequestBody MinetInboundRecordRequests.PreauthStatusUpdate request) {
        return minetInboundRecordService.applyPreauthStatus(request);
    }
}
