package com.travel.insurance.publicpurchase.scan;

/** Scanning cannot run right now (OCR engine missing, timed out or busy); mapped to 503 so the visitor types instead. */
public class PassportScanUnavailableException extends RuntimeException {

    public PassportScanUnavailableException(String message) {
        super(message);
    }

    public PassportScanUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
