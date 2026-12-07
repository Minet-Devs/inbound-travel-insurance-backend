package com.travel.insurance.publicpurchase.scan;

/** The client has used up its passport scans for now; mapped to 429. */
public class TooManyScansException extends RuntimeException {

    public TooManyScansException() {
        super("Too many passport scans; please wait a minute or enter your details manually");
    }
}
