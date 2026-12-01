package com.travel.insurance.preauthorization;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PreauthorizationCsvWriterTest {

    @Test
    void escapesSeparatorsQuotesAndNewlines() {
        assertThat(PreauthorizationCsvWriter.escape("plain")).isEqualTo("plain");
        assertThat(PreauthorizationCsvWriter.escape("a,b")).isEqualTo("\"a,b\"");
        assertThat(PreauthorizationCsvWriter.escape("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
        assertThat(PreauthorizationCsvWriter.escape("line1\nline2")).isEqualTo("\"line1\nline2\"");
    }

    @Test
    void neutralisesFormulaInjectionButKeepsNegativeNumbers() {
        assertThat(PreauthorizationCsvWriter.escape("=HYPERLINK(\"x\")")).startsWith("\"'=HYPERLINK");
        assertThat(PreauthorizationCsvWriter.escape("@cmd")).isEqualTo("'@cmd");
        assertThat(PreauthorizationCsvWriter.escape("-12.50")).isEqualTo("-12.50");
    }

    @Test
    void writesHeaderWithBomForEmptyExport() {
        String csv = new String(PreauthorizationCsvWriter.write(List.of()), StandardCharsets.UTF_8);

        assertThat(csv).startsWith("﻿Pre-auth ID,Created,Status");
        assertThat(csv.lines()).hasSize(1);
    }
}
