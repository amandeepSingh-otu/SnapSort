package com.snapsort.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;

/** Response of POST /extract (snake_case from Python, see model-service/app.py). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ExtractResponse(
        Receipt receipt,
        @JsonProperty("receipt_json") String receiptJson,
        @JsonProperty("totals_match") Boolean totalsMatch,
        @JsonProperty("json_ok") boolean jsonOk,
        String model,
        @JsonProperty("extraction_ms") int extractionMs,
        @JsonProperty("raw_output") String rawOutput) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Receipt(
            String merchant,
            String date,
            String currency,
            List<Item> items,
            BigDecimal subtotal,
            BigDecimal tax,
            BigDecimal total) {

        public List<Item> itemsOrEmpty() {
            return items == null ? List.of() : items;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(
            @JsonProperty("raw_text") String rawText,
            @JsonProperty("normalized_name") String normalizedName,
            BigDecimal quantity,
            @JsonProperty("unit_price") BigDecimal unitPrice,
            @JsonProperty("line_total") BigDecimal lineTotal) {

        /** The text we embed: the cleaned-up name if the model produced one, else the raw receipt line. */
        public String textForEmbedding() {
            if (normalizedName != null && !normalizedName.isBlank()) {
                return normalizedName.trim();
            }
            if (rawText != null && !rawText.isBlank()) {
                return rawText.trim();
            }
            return "item";
        }
    }
}
