package com.example.platform.infrastructure.storage;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;

/**
 * Private objects scoped to the configured prefix. Callers authorize access and supply relative keys.
 * A failed write can have reached the store. Retain the key for reconciliation or cleanup.
 */
public interface ObjectStorage {
    /** The caller owns the stream and supplies its exact byte length. */
    void put(String key, InputStream content, long length, String contentType) throws IOException;

    /** The caller must close the returned stream. Missing objects raise NoSuchFileException. */
    InputStream get(String key) throws IOException;

    /** Deleting a missing object succeeds. */
    void delete(String key) throws IOException;

    /** Authorize a GET for 1 to 300 whole seconds. The signed URI is a temporary credential. */
    URI presignGet(String key, Duration ttl) throws IOException;
}
