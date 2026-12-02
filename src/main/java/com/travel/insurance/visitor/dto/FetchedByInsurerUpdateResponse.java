package com.travel.insurance.visitor.dto;

import java.util.List;

/** Outcome of a bulk fetchedByInsurer update: visitors updated, and passport numbers that matched no visitor. */
public record FetchedByInsurerUpdateResponse(
        List<InsurerVisitorResponse> updated,
        List<String> notFound
) {
}
