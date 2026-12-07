package com.travel.insurance.publicpurchase;

/** The eTA source could not be reached; mapped to 503 so the visitor is told to try again. */
public class EtaServiceUnavailableException extends RuntimeException {

    public EtaServiceUnavailableException(String message) {
        super(message);
    }

    public EtaServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
