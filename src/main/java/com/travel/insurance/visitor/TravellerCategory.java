package com.travel.insurance.visitor;

/**
 * Special traveller categories a self-registering visitor may declare. They need no Kenyan eTA,
 * and buying the inbound cover is optional for them.
 */
public enum TravellerCategory {
    PERMANENT_RESIDENT,
    WORK_PERMIT,
    RE_ENTRY_PASS,
    AIRPORT_TRANSIT,
    SHIP_TRANSIT,
    CREW_MEMBER,
    PRIVATE_AIRCRAFT_OWNER,
    UN_LAISSEZ_PASSER,
    AU_LAISSEZ_PASSER,
    /** Subject to review by staff. */
    REFUGEE_OR_STATELESS
}
