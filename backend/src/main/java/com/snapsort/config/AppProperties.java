package com.snapsort.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Everything under {@code snapsort:} in application.yml. Each value can be overridden with an
 * environment variable (see application.yml for the names). Validated at startup, so a bad value
 * fails fast instead of at the first request.
 */
@Validated
@ConfigurationProperties(prefix = "snapsort")
public record AppProperties(@Valid @NotNull ModelService modelService,
                            @Valid @NotNull Storage storage,
                            @Valid @NotNull Classification classification,
                            @Valid @NotNull Processing processing) {

    public record ModelService(@NotBlank String url, @NotNull Duration connectTimeout,
                               @NotNull Duration readTimeout) {
    }

    public record Storage(@NotBlank String dir) {
    }

    /** Below {@code similarityThreshold} an item is flagged for review. */
    public record Classification(@DecimalMin("0.0") @DecimalMax("1.0") double similarityThreshold) {
    }

    /** Background workers that read receipts. The model service handles one request at a time anyway. */
    public record Processing(int workers, int queueCapacity) {
    }
}
