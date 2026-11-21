package com.snapsort.common;

/** The client sent something we can't use. Maps to 400. */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}
