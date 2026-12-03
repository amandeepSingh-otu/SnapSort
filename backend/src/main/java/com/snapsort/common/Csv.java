package com.snapsort.common;

import java.util.List;
import java.util.stream.Collectors;

/** Minimal RFC 4180 CSV writing. */
public final class Csv {

    private Csv() {
    }

    public static String row(List<?> values) {
        return values.stream().map(Csv::cell).collect(Collectors.joining(","));
    }

    public static String cell(Object value) {
        if (value == null) {
            return "";
        }
        String v = value.toString();
        boolean quote = v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r");
        return quote ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }
}
