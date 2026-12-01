package com.travel.insurance.preauthorization;

import com.travel.insurance.preauthorization.dto.PreauthorizationResponse;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Renders the pre-authorization list as RFC 4180 CSV (UTF-8 with BOM so Excel detects the encoding). */
final class PreauthorizationCsvWriter {

    private static final List<String> HEADER = List.of(
            "Pre-auth ID", "Created", "Status", "Visitor", "Passport", "Service provider", "Benefit",
            "ICD-11 code", "Diagnosis", "Visit type", "Requested amount", "Approved amount",
            "Approved amount (USD)", "Enhancement rounds", "Converted to claim", "Decided at", "Decision reason");

    private PreauthorizationCsvWriter() {
    }

    static byte[] write(List<PreauthorizationResponse> rows) {
        StringBuilder csv = new StringBuilder("﻿");
        csv.append(line(HEADER.stream())).append("\r\n");
        for (PreauthorizationResponse p : rows) {
            csv.append(line(Stream.of(
                    p.id(), p.createdDate(), p.status(), p.visitorName(), p.passportNumber(),
                    p.serviceProviderName(), p.benefitName(), p.icd11Code(), p.icd11Title(), p.visitType(),
                    p.requestedAmount(), p.approvedAmount(), p.approvedAmountInDollars(),
                    p.enhancements() != null ? p.enhancements().size() : 0,
                    Boolean.TRUE.equals(p.convertedToClaim()) ? "Yes" : "No",
                    p.decidedAt(), p.decisionReason()))).append("\r\n");
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String line(Stream<?> values) {
        return values.map(value -> escape(Objects.toString(value, ""))).collect(Collectors.joining(","));
    }

    /** Quotes when needed and neutralises spreadsheet formula injection. */
    static String escape(String value) {
        String safe = !value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0 && !isNumber(value)
                ? "'" + value
                : value;
        if (safe.contains(",") || safe.contains("\"") || safe.contains("\n") || safe.contains("\r")) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    private static boolean isNumber(String value) {
        try {
            new java.math.BigDecimal(value);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
