package com.snapsort.common;

/** Something doesn't exist, or belongs to another user (we never reveal which). Maps to 404. */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String what, long id) {
        super(what + " " + id + " not found");
    }
}
