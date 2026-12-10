package com.travel.insurance.minet;

import java.util.List;

public interface MinetVisitorSyncService {

    /**
     * Sends the visitor with the given passport number to Minet and, only once Minet accepted it,
     * sets {@code sent_to_minet = true}. Sends again if the flag was already set. Throws
     * {@code ResourceNotFoundException} for an unknown passport, {@code IllegalStateException} when the
     * visitor has no certificate serial number yet, and {@link MinetClientException} when Minet fails.
     */
    /**
     * Sends each visitor to Minet using a single access token for the whole batch and marks the ones Minet
     * accepted {@code sent_to_minet}. A visitor without a certificate serial number, or one Minet rejects, is
     * logged and skipped without stopping the rest (it can still be synced individually later).
     *
     * @return how many visitors Minet accepted
     */
    int syncVisitors(java.util.Collection<java.util.UUID> visitorIds);

    MinetSyncResponse syncByPassportNumber(String passportNumber);

    /**
     * Up to {@code limit} members not yet sent to Minet, oldest first, in the Minet member shape.
     * Every member returned is flagged {@code sent_to_minet = true}. Throws
     * {@code IllegalArgumentException} when {@code limit} is less than 1.
     */
    List<MinetVisitorRequest> listUnsentMembers(int limit);

    /**
     * The member (visitor) with this certificate serial number, in the Minet member shape. Throws
     * {@code ResourceNotFoundException} for an unknown certificate number.
     */
    MinetVisitorRequest getMemberByCertificateNumber(String certificateNumber);
}
