package com.travel.insurance.minet;

public class MinetClientException extends RuntimeException {

    /** Minet's HTTP status when it answered with an error; null when it could not be reached. */
    private final Integer statusCode;

    public MinetClientException(String message) {
        this(message, null);
    }

    public MinetClientException(String message, Integer statusCode) {
        super(message);
        this.statusCode = statusCode;
    }

    public Integer getStatusCode() {
        return statusCode;
    }
}
