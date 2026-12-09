package com.travel.insurance.minet;

/**
 * A claim or pre-authorization sent by Minet cannot be matched to our data (no visitor with the passport, no
 * provider mapped to the Minet provider, no matching benefit). Answered with 422 so Minet records the reason
 * and retries once the data is fixed.
 */
public class MinetMatchException extends RuntimeException {

    public MinetMatchException(String message) {
        super(message);
    }
}
