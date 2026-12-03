package com.snapsort.receipt;

import com.snapsort.common.BadRequestException;
import com.snapsort.config.AppProperties;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/internal/receipt-jobs")
class ReceiptJobController {

    private static final String SECRET = "X-Receipt-Worker-Secret";
    private static final String LEASE = "X-Receipt-Job-Lease";
    private static final int MAX_RESULT_BYTES = 8 * 1024 * 1024;

    record Failure(boolean retryable, String message) {
    }

    private final ReceiptJobService service;
    private final ObjectMapper mapper;
    private final byte[] secret;

    ReceiptJobController(ReceiptJobService service, ObjectMapper mapper, AppProperties props) {
        this.service = service;
        this.mapper = mapper;
        this.secret = props.receiptQueue().workerSecret().getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/{jobId}/start")
    ResponseEntity<ReceiptJobRepository.Claim> start(@RequestHeader(name = SECRET, required = false) String key,
                                                     @PathVariable long jobId, @RequestParam int attempt) {
        authenticate(key);
        return service.start(jobId, attempt).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/{jobId}/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void heartbeat(@RequestHeader(name = SECRET, required = false) String key, @RequestHeader(LEASE) UUID token,
                   @PathVariable long jobId) {
        authenticate(key);
        service.heartbeat(jobId, token);
    }

    @PutMapping(path = "/{jobId}/result", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void result(@RequestHeader(name = SECRET, required = false) String key, @RequestHeader(LEASE) UUID token,
                @PathVariable long jobId, HttpServletRequest request) throws IOException {
        authenticate(key);
        service.complete(jobId, token, readBody(request, ReceiptJobResult.class, MAX_RESULT_BYTES));
    }

    @PostMapping(path = "/{jobId}/failure", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void failure(@RequestHeader(name = SECRET, required = false) String key, @RequestHeader(LEASE) UUID token,
                 @PathVariable long jobId, HttpServletRequest request) throws IOException {
        authenticate(key);
        var failure = readBody(request, Failure.class, 4096);
        service.fail(jobId, token, failure.retryable(), failure.message());
    }

    private void authenticate(String key) {
        if (key == null || !MessageDigest.isEqual(secret, key.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid receipt worker credentials");
        }
    }

    private <T> T readBody(HttpServletRequest request, Class<T> type, int limit) throws IOException {
        if (request.getContentLengthLong() > limit) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Receipt job payload is too large");
        }
        byte[] body = request.getInputStream().readNBytes(limit + 1);
        if (body.length > limit) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Receipt job payload is too large");
        }
        try {
            T payload = mapper.readValue(body, type);
            if (payload == null) {
                throw new BadRequestException("Expected a receipt job payload");
            }
            return payload;
        } catch (JacksonException e) {
            throw new BadRequestException("Invalid receipt job JSON");
        }
    }
}
