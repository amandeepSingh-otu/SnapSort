package com.snapsort.model;

/** The Python model service is down, timed out, or rejected the request. Maps to 502. */
public class ModelServiceException extends RuntimeException {

    public ModelServiceException(String message) {
        super(message);
    }

    public ModelServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
