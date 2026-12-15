package com.travel.insurance.common.actor;

/**
 * Who did a write, as reported by the Minet provider portal in the {@code actor} part of the request. Set by the
 * client, so it is for attribution and the DIRECT/PROXY classification only, never for authorisation. Any field
 * may be an empty string.
 */
public record Actor(String username, String providerUserId, String inboundUserId) {

    public static final String REQUEST_ATTRIBUTE = Actor.class.getName();
}
