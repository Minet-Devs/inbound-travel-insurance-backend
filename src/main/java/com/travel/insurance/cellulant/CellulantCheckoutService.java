package com.travel.insurance.cellulant;

import com.travel.insurance.cellulant.dto.CellulantPaymentStatus;
import com.travel.insurance.cellulant.dto.CheckoutLinkRequest;
import com.travel.insurance.cellulant.dto.CheckoutLinkResponse;

public interface CellulantCheckoutService {

    CheckoutLinkResponse createCheckoutLink(CheckoutLinkRequest request);

    /** Asks Tingg for the current status of a checkout; throws {@code CellulantClientException} when it cannot be reached. */
    CellulantPaymentStatus queryPaymentStatus(String merchantTransactionId);
}
