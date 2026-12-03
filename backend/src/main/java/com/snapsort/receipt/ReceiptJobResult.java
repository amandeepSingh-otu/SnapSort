package com.snapsort.receipt;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;

/** Normalized extraction and embeddings sent by the worker. Vectors follow item order. */
record ReceiptJobResult(Receipt receipt, String model, int extractionMs, Boolean totalsMatch,
                        String embeddingModel, int embeddingMs, List<float[]> vectors) {

    record Receipt(String merchant, String date, String currency, List<Item> items,
                   BigDecimal subtotal, BigDecimal tax, BigDecimal total) {
    }

    record Item(@JsonProperty("raw_text") String rawText,
                @JsonProperty("normalized_name") String normalizedName,
                BigDecimal quantity,
                @JsonProperty("unit_price") BigDecimal unitPrice,
                @JsonProperty("line_total") BigDecimal lineTotal) {
    }
}
