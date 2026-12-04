package com.blueai.service.rag.document;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Optional;

public interface DocumentStoragePort {

    void store(String storageKey, byte[] bytes, String contentType);

    byte[] readBytes(String storageKey);

    default InputStream openStream(String storageKey) {
        return new ByteArrayInputStream(readBytes(storageKey));
    }

    boolean delete(String storageKey);

    boolean exists(String storageKey);

    default Optional<Path> resolveLocalPath(String storageKey) {
        return Optional.empty();
    }
}
