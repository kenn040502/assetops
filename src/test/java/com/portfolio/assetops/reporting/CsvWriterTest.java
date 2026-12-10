package com.portfolio.assetops.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringWriter;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class CsvWriterTest {

    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+1", "-2+3", "@SUM(A1:A2)", "\t=cmd", "\r=cmd",
            "=HYPERLINK(\"http://evil.example\",\"click\")"})
    void cellsThatCouldRunAsFormulasArePrefixedWithAQuote(String value) {
        String cell = CsvWriter.cell(value);
        assertThat(cell).startsWith("\"'");
        // Unquoting gives back the original text behind the neutralising quote.
        assertThat(cell.substring(2, cell.length() - 1).replace("\"\"", "\"")).isEqualTo(value);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Replaced seal|\"Replaced seal\"",
            "a=b|\"a=b\"",
            "Pump 1, bearing|\"Pump 1, bearing\"",
            "6\" flange|\"6\"\" flange\""})
    void ordinaryTextIsQuotedAndQuotesAreDoubled(String value, String expected) {
        assertThat(CsvWriter.cell(value)).isEqualTo(expected);
    }

    @Test
    void nullAndNonStringValues() {
        assertThat(CsvWriter.cell(null)).isEqualTo("\"\"");
        assertThat(CsvWriter.cell(42L)).isEqualTo("\"42\"");
        assertThat(CsvWriter.cell(LocalDate.of(2026, 12, 11))).isEqualTo("\"2026-12-11\"");
    }

    @Test
    void rowsEndWithCrlfAndEmbeddedLineBreaksStayInsideTheirCell() {
        StringWriter out = new StringWriter();
        CsvWriter csv = new CsvWriter(out);
        csv.row(List.of("id", "notes"));
        csv.row(Arrays.asList(7, "line one\nline two"));

        assertThat(out.toString()).isEqualTo("\"id\",\"notes\"\r\n\"7\",\"line one\nline two\"\r\n");
    }
}
