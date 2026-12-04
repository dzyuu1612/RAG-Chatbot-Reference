package com.blueai.service.rag.document;

import com.blueai.config.auth.ApiException;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Optional;

public class LocalFileDocumentStorageAdapter implements DocumentStoragePort {

    private final Path storageRoot;

    public LocalFileDocumentStorageAdapter(String storageDirectory) {
        this(Path.of(storageDirectory));
    }

    public LocalFileDocumentStorageAdapter(Path storageRoot) {
        this.storageRoot = storageRoot.toAbsolutePath().normalize();
    }

    public Path getStorageRoot() {
        return storageRoot;
    }

    @Override
    public void store(String storageKey, byte[] bytes, String contentType) {
        if (bytes == null || bytes.length == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE_CONTENT", "Document length is invalid.");
        }
        Path destination = resolveValidatedPath(storageKey);
        try {
            Files.createDirectories(destination.getParent());
            Files.write(
                    destination,
                    bytes,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
            );
        } catch (IOException ex) {
            deleteQuietly(destination);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_FAILED", "Unable to store document.");
        }
    }

    @Override
    public byte[] readBytes(String storageKey) {
        Path path = resolveValidatedPath(storageKey);
        if (!Files.isRegularFile(path)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_FILE_NOT_FOUND", "Document file was not found in storage.");
        }
        try {
            return Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to read document.");
        }
    }

    @Override
    public InputStream openStream(String storageKey) {
        Path path = resolveValidatedPath(storageKey);
        if (!Files.isRegularFile(path)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_FILE_NOT_FOUND", "Document file was not found in storage.");
        }
        try {
            return Files.newInputStream(path, StandardOpenOption.READ);
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to read document.");
        }
    }

    @Override
    public boolean delete(String storageKey) {
        Path path = resolveValidatedPath(storageKey);
        return deleteQuietly(path);
    }

    @Override
    public boolean exists(String storageKey) {
        Path path = resolveValidatedPath(storageKey);
        return Files.isRegularFile(path);
    }

    @Override
    public Optional<Path> resolveLocalPath(String storageKey) {
        return Optional.of(resolveValidatedPath(storageKey));
    }

    public Path resolveValidatedPath(String storageKey) {
        String normalizedKey = validateAndNormalizeStorageKey(storageKey);
        Path destination = storageRoot.resolve(normalizedKey).normalize();
        if (!destination.startsWith(storageRoot) || destination.equals(storageRoot)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_PATH", "Document storage path is invalid.");
        }
        return destination;
    }

    static String validateAndNormalizeStorageKey(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_PATH", "Document storage path is invalid.");
        }
        if (storageKey.chars().anyMatch(Character::isISOControl) || storageKey.indexOf('\\') >= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_PATH", "Document storage path is invalid.");
        }
        String trimmed = storageKey.trim();
        if (trimmed.startsWith("/") || trimmed.endsWith("/")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_PATH", "Document storage path is invalid.");
        }
        String[] segments = trimmed.split("/");
        if (segments.length == 0 || Arrays.stream(segments).anyMatch(seg -> seg.isEmpty() || ".".equals(seg) || "..".equals(seg))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STORAGE_PATH", "Document storage path is invalid.");
        }
        return String.join("/", segments);
    }

    private static boolean deleteQuietly(Path destination) {
        try {
            Files.deleteIfExists(destination);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }
}
