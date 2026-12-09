package com.travel.insurance.common.domain;

import java.util.UUID;

/**
 * Outcome of importing a Minet claim or pre-authorization.
 *
 * @param id      our id for the record (Minet stores it as its inbound reference)
 * @param created false when the record had already been imported (a re-send); nothing was changed
 */
public record MinetImportResult(UUID id, boolean created) {
}
