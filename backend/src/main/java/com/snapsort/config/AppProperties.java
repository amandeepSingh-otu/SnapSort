package com.snapsort.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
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
                            @Valid @NotNull ReceiptQueue receiptQueue) {

    public record ModelService(@NotBlank String url, @NotNull Duration connectTimeout,
                               @NotNull Duration readTimeout) {
    }

    public record Storage(@NotBlank String dir) {
    }

    /** Below {@code similarityThreshold} an item is flagged for review. */
    public record Classification(@DecimalMin("0.0") @DecimalMax("1.0") double similarityThreshold) {
    }

    public record ReceiptQueue(@NotBlank String workerSecret, @Min(2) int leaseSeconds,
                               @Min(1) int heartbeatSeconds, @Min(1) int attemptTimeoutSeconds,
                               @Min(1) int maxAttempts, @Min(0) @Max(3600) int backoffSeconds,
                               @Min(100) int recoveryIntervalMs) {
        @AssertTrue(message = "Heartbeat must be shorter than the lease and attempt timeout")
        public boolean isHeartbeatWithinLease() {
            return heartbeatSeconds < leaseSeconds && heartbeatSeconds < attemptTimeoutSeconds;
        }
    }
}
