package com.snapsort.common;

/** The request is valid but clashes with the current state (duplicate name, wrong status). Maps to 409. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
