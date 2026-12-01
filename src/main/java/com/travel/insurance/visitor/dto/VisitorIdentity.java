package com.travel.insurance.visitor.dto;

/** Minimal visitor identity (decrypted) for cross-feature display, e.g. the OTP list. */
public record VisitorIdentity(String fullName, String passportNumber) {
}
