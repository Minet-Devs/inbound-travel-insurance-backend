package com.travel.insurance.cellulant;

public class CellulantClientException extends RuntimeException {

    public CellulantClientException(String message) {
        super(message);
    }

    public CellulantClientException(String message, Throwable cause) {
        super(message, cause);
    }
}
