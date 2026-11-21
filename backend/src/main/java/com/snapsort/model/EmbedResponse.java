package com.snapsort.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Response of POST /embed: one L2-normalized vector per input text, in order. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EmbedResponse(String model, int dim, List<float[]> vectors,
                            @JsonProperty("embedding_ms") int embeddingMs) {

    public float[] first() {
        return vectors.getFirst();
    }
}
