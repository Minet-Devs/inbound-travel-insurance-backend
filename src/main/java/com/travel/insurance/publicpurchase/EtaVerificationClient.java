package com.travel.insurance.publicpurchase;

/** Looks a passport up in the Kenya eTA system. Implementations must throw, never return PAID, on upstream failure. */
public interface EtaVerificationClient {

    /** @throws EtaServiceUnavailableException when the eTA source cannot be reached or answers unexpectedly */
    EtaResult verify(String passportNumber, String nationality);

    record EtaResult(boolean paid, String etaReference) {
    }
}
