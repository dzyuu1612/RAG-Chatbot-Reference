package com.blueai.rag.document.service;

import com.blueai.auth.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Bounded format checks before a document is queued; not an antivirus or full parser. */
public final class DocumentContentValidator {
    private static final long MAX_EXPANDED_BYTES = 64L * 1024 * 1024;
    private static final long MAX_ENTRY_BYTES = 16L * 1024 * 1024;
    private static final int MAX_ENTRIES = 2048;
    private static final int PDF_TRAILER_WINDOW_BYTES = 4096;
    private static final int MAX_PDF_OBJECTS = 25_000;
    private static final int MAX_PDF_OBJ_STREAMS = 1_000;
    private static final Pattern PDF_ENCRYPT_PATTERN = Pattern.compile("/Encrypt(?=[\\s<\\[/(0-9])");
    private static final int DEFAULT_CHUNK_SIZE = 1_000;
    private static final int DEFAULT_CHUNK_OVERLAP = 150;
    private static final int MIN_CHUNK_SIZE = 200;
    private static final int MAX_CHUNK_SIZE = 4_000;

    private DocumentContentValidator() { }

    record ChunkSettings(int chunkSize, int chunkOverlap) { }

    static ChunkSettings validateChunkSettings(Integer requestedChunkSize, Integer requestedChunkOverlap) {
        int chunkSize = requestedChunkSize == null ? DEFAULT_CHUNK_SIZE : requestedChunkSize;
        if (chunkSize < MIN_CHUNK_SIZE || chunkSize > MAX_CHUNK_SIZE) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_CHUNK_SIZE",
                    "chunkSize must be between 200 and 4000 characters."
            );
        }
        int maxChunkOverlap = chunkSize / 4;
        int chunkOverlap = requestedChunkOverlap == null
                ? Math.min(DEFAULT_CHUNK_OVERLAP, maxChunkOverlap)
                : requestedChunkOverlap;
        if (chunkOverlap < 0 || chunkOverlap > maxChunkOverlap) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_CHUNK_OVERLAP",
                    "chunkOverlap must be between 0 and chunkSize / 4 (at most " + maxChunkOverlap + ")."
            );
        }
        return new ChunkSettings(chunkSize, chunkOverlap);
    }

    static void validate(Path file, String extension) throws IOException {
        switch (extension) {
            case ".pdf" -> validatePdf(file);
            case ".docx" -> validateDocx(file);
            default -> validateText(file);
        }
    }

    private static void validatePdf(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            byte[] headerBytes = input.readNBytes(8);
            String header = new String(headerBytes, StandardCharsets.US_ASCII);
            if (!header.matches("%PDF-[12]\\.[0-9]")) {
                throw invalid("The PDF signature is invalid.");
            }

            byte[] tail = new byte[PDF_TRAILER_WINDOW_BYTES];
            int tailLen = headerBytes.length;
            System.arraycopy(headerBytes, 0, tail, 0, headerBytes.length);

            String prevEncryptTail = new String(headerBytes, StandardCharsets.ISO_8859_1);
            String prevEndobjTail = prevEncryptTail.length() > 5
                    ? prevEncryptTail.substring(prevEncryptTail.length() - 5)
                    : prevEncryptTail;
            String prevObjStmTail = prevEncryptTail.length() > 6
                    ? prevEncryptTail.substring(prevEncryptTail.length() - 6)
                    : prevEncryptTail;

            long objectCount = 0;
            long objStreamCount = 0;
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (read == 0) {
                    continue;
                }
                if (read >= PDF_TRAILER_WINDOW_BYTES) {
                    System.arraycopy(buffer, read - PDF_TRAILER_WINDOW_BYTES, tail, 0, PDF_TRAILER_WINDOW_BYTES);
                    tailLen = PDF_TRAILER_WINDOW_BYTES;
                } else {
                    int keep = Math.min(tailLen, PDF_TRAILER_WINDOW_BYTES - read);
                    if (keep > 0 && tailLen > keep) {
                        System.arraycopy(tail, tailLen - keep, tail, 0, keep);
                    }
                    System.arraycopy(buffer, 0, tail, keep, read);
                    tailLen = keep + read;
                }

                String chunk = new String(buffer, 0, read, StandardCharsets.ISO_8859_1);
                String encryptWindow = prevEncryptTail + chunk;
                if (PDF_ENCRYPT_PATTERN.matcher(encryptWindow).find()) {
                    throw invalid("Encrypted PDF documents are not supported.");
                }
                prevEncryptTail = encryptWindow.length() > 16
                        ? encryptWindow.substring(encryptWindow.length() - 16)
                        : encryptWindow;

                String endobjWindow = prevEndobjTail + chunk;
                objectCount += countOccurrences(endobjWindow, "endobj");
                prevEndobjTail = endobjWindow.length() > 5
                        ? endobjWindow.substring(endobjWindow.length() - 5)
                        : endobjWindow;

                String objStmWindow = prevObjStmTail + chunk;
                objStreamCount += countOccurrences(objStmWindow, "/ObjStm");
                prevObjStmTail = objStmWindow.length() > 6
                        ? objStmWindow.substring(objStmWindow.length() - 6)
                        : objStmWindow;

                if (objectCount > MAX_PDF_OBJECTS || objStreamCount > MAX_PDF_OBJ_STREAMS) {
                    throw invalid("The PDF structure exceeds safe object limits.");
                }
            }

            String trailerWindow = new String(tail, 0, tailLen, StandardCharsets.ISO_8859_1);
            if (!trailerWindow.contains("%%EOF")) {
                throw invalid("The PDF trailer is missing or truncated.");
            }
        }
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(token, index)) != -1) {
            count++;
            index += token.length();
        }
        return count;
    }

    private static void validateText(Path file) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try (var reader = new InputStreamReader(Files.newInputStream(file), decoder)) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                for (int i = 0; i < read; i++) {
                    char value = buffer[i];
                    if (Character.isISOControl(value) && value != '\n' && value != '\r' && value != '\t') {
                        throw invalid("Text documents must be UTF-8 text without binary control characters.");
                    }
                }
            }
        } catch (java.nio.charset.CharacterCodingException exception) {
            throw invalid("Text documents must be valid UTF-8.");
        }
    }

    private static void validateDocx(Path file) throws IOException {
        Set<String> names = new HashSet<>();
        long totalBytes = 0;
        try (var zip = new ZipFile(file.toFile())) {
            var entries = zip.entries();
            byte[] buffer = new byte[8192];
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String name = entry.getName();
                if (!names.add(name) || names.size() > MAX_ENTRIES || !safeEntryName(name)) {
                    throw invalid("The DOCX archive contains invalid entries.");
                }
                String lowerName = name.toLowerCase(java.util.Locale.ROOT);
                if (lowerName.endsWith("vbaproject.bin") || lowerName.startsWith("word/embeddings/")) {
                    throw invalid("Macros and embedded objects are not supported in knowledge-base DOCX files.");
                }
                if (entry.getSize() > MAX_ENTRY_BYTES || entry.getSize() < 0) {
                    throw invalid("The DOCX archive exceeds safe extraction limits.");
                }
                if (entry.isDirectory()) { continue; }
                long entryBytes = 0;
                try (var input = zip.getInputStream(entry)) {
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        entryBytes += read;
                        totalBytes += read;
                        if (entryBytes > MAX_ENTRY_BYTES || totalBytes > MAX_EXPANDED_BYTES) {
                            throw invalid("The DOCX archive exceeds safe extraction limits.");
                        }
                    }
                }
                if (entryBytes != entry.getSize()) {
                    throw invalid("The DOCX archive contains inconsistent entries.");
                }
            }
            if (!names.contains("[Content_Types].xml") || !names.contains("_rels/.rels")
                    || !names.contains("word/document.xml")) {
                throw invalid("The upload is not a DOCX document package.");
            }
        } catch (java.util.zip.ZipException exception) {
            throw invalid("The DOCX archive is malformed.");
        }
    }

    private static boolean safeEntryName(String name) {
        if (name.isBlank() || name.startsWith("/") || name.contains("\\") || name.contains(":")) {
            return false;
        }
        for (String segment : name.split("/")) {
            if (segment.equals("..") || segment.equals(".")) { return false; }
        }
        return name.chars().noneMatch(Character::isISOControl);
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE_CONTENT", message);
    }
}
