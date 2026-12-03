package com.snapsort.storage;

/** Where receipt photos live. Local disk now; an S3 implementation can be added later without other changes. */
public interface ImageStorage {

    void save(String key, byte[] bytes);

    /** @throws StorageException if the image is missing or unreadable */
    byte[] load(String key);

    void delete(String key);

    static String keyFor(long userId, long receiptId) {
        return "users/" + userId + "/receipts/" + receiptId + ".img";
    }
}
