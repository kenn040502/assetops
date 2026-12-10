package com.portfolio.assetops.reporting;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.List;

/**
 * Minimal RFC 4180 CSV writer with spreadsheet formula-injection protection.
 *
 * <p>A text cell starting with {@code = + - @}, tab or carriage return could be run as a formula
 * when the file is opened in Excel, LibreOffice or Google Sheets (for example a description of
 * {@code =HYPERLINK("http://evil.example","click")}). Such cells are prefixed with a single quote,
 * which spreadsheets show as literal text (OWASP "CSV Injection" guidance). Every cell is quoted
 * and embedded quotes are doubled, so commas, quotes and line breaks in user text cannot shift columns.
 * Lines end with CRLF.
 */
public final class CsvWriter {

    private static final String FORMULA_TRIGGERS = "=+-@\t\r";

    private final Writer out;

    public CsvWriter(Writer out) {
        this.out = out;
    }

    /** Writes one row; null cells become empty. */
    public void row(List<?> cells) {
        try {
            for (int i = 0; i < cells.size(); i++) {
                if (i > 0) {
                    out.write(',');
                }
                out.write(cell(cells.get(i)));
            }
            out.write("\r\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The escaped, quoted form of one value. */
    static String cell(Object value) {
        if (value == null) {
            return "\"\"";
        }
        String text = value.toString();
        if (!text.isEmpty() && FORMULA_TRIGGERS.indexOf(text.charAt(0)) >= 0) {
            text = "'" + text;
        }
        return '"' + text.replace("\"", "\"\"") + '"';
    }
}
