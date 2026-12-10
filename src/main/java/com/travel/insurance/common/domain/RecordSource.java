package com.travel.insurance.common.domain;

/** Where a claim or pre-authorization was created. */
public enum RecordSource {
    /** Created in this system (provider portal, insurer, bulk upload). */
    INBOUND,
    /** Created in Minet for a Minet member on an INBOUND scheme, then imported here. */
    MINET
}
