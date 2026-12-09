package com.travel.insurance.minet;

/**
 * Imports claims and pre-authorizations Minet creates for its members on INBOUND schemes, and applies
 * Minet's pre-authorization status changes.
 */
public interface MinetInboundRecordService {

    MinetInboundRecordRequests.ImportResponse importClaim(MinetInboundRecordRequests.Claim request);

    MinetInboundRecordRequests.ImportResponse importPreauth(MinetInboundRecordRequests.Preauth request);

    MinetInboundRecordRequests.PreauthStatusUpdateResponse applyPreauthStatus(
            MinetInboundRecordRequests.PreauthStatusUpdate request);
}
