package com.blueai.service.rag.document;

import com.blueai.config.auth.ApiException;
import org.springframework.http.HttpStatus;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;

public class S3CompatibleDocumentStorageAdapter implements DocumentStoragePort {

    private static final String SERVICE_NAME = "s3";
    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final String TERMINATION = "aws4_request";
    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final String EMPTY_PAYLOAD_SHA256 =
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final DateTimeFormatter AMZ_DATE_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private final HttpClient httpClient;
    private final URI endpointUri;
    private final String bucket;
    private final String region;
    private final String accessKey;
    private final String secretKey;
    private final Clock clock;

    public S3CompatibleDocumentStorageAdapter(
            String endpoint,
            String bucket,
            String region,
            String accessKey,
            String secretKey
    ) {
        this(
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(10))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                endpoint,
                bucket,
                region,
                accessKey,
                secretKey,
                Clock.systemUTC()
        );
    }

    public S3CompatibleDocumentStorageAdapter(
            HttpClient httpClient,
            String endpoint,
            String bucket,
            String region,
            String accessKey,
            String secretKey,
            Clock clock
    ) {
        if (endpoint == null || endpoint.isBlank()) {
            throw new IllegalArgumentException("app.documents.s3.endpoint is required when storage-backend=s3.");
        }
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("app.documents.s3.bucket is required when storage-backend=s3.");
        }
        if (accessKey == null || accessKey.isBlank() || secretKey == null || secretKey.isBlank()) {
            throw new IllegalArgumentException("app.documents.s3.access-key and secret-key are required when storage-backend=s3.");
        }
        URI parsed = URI.create(endpoint.trim().replaceAll("/+$", ""));
        if (parsed.getScheme() == null || parsed.getHost() == null) {
            throw new IllegalArgumentException("app.documents.s3.endpoint must include scheme and host.");
        }
        this.httpClient = httpClient;
        this.endpointUri = parsed;
        this.bucket = bucket.trim();
        this.region = (region == null || region.isBlank()) ? "us-east-1" : region.trim();
        this.accessKey = accessKey.trim();
        this.secretKey = secretKey.trim();
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Override
    public void store(String storageKey, byte[] bytes, String contentType) {
        if (bytes == null || bytes.length == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE_CONTENT", "Document length is invalid.");
        }
        String normalizedKey = LocalFileDocumentStorageAdapter.validateAndNormalizeStorageKey(storageKey);
        String payloadHash = sha256Hex(bytes);
        HttpRequest.Builder builder = signedRequest("PUT", normalizedKey, payloadHash)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes));
        if (contentType != null && !contentType.isBlank()) {
            builder.header("Content-Type", contentType.trim());
        }
        try {
            HttpResponse<Void> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ApiException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "DOCUMENT_STORAGE_FAILED",
                        "S3 PUT failed with status " + response.statusCode() + "."
                );
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_FAILED", "Unable to store document.");
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_FAILED", "Unable to store document.");
        }
    }

    @Override
    public byte[] readBytes(String storageKey) {
        String normalizedKey = LocalFileDocumentStorageAdapter.validateAndNormalizeStorageKey(storageKey);
        HttpRequest request = signedRequest("GET", normalizedKey, EMPTY_PAYLOAD_SHA256)
                .GET()
                .build();
        try {
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 404) {
                throw new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_FILE_NOT_FOUND", "Document file was not found in storage.");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ApiException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "DOCUMENT_STORAGE_READ_FAILED",
                        "S3 GET failed with status " + response.statusCode() + "."
                );
            }
            return response.body();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to read document.");
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to read document.");
        }
    }

    @Override
    public InputStream openStream(String storageKey) {
        String normalizedKey = LocalFileDocumentStorageAdapter.validateAndNormalizeStorageKey(storageKey);
        HttpRequest request = signedRequest("GET", normalizedKey, EMPTY_PAYLOAD_SHA256)
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() == 404) {
                closeQuietly(response.body());
                throw new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_FILE_NOT_FOUND", "Document file was not found in storage.");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                closeQuietly(response.body());
                throw new ApiException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "DOCUMENT_STORAGE_READ_FAILED",
                        "S3 GET failed with status " + response.statusCode() + "."
                );
            }
            return response.body();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to read document.");
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to read document.");
        }
    }

    @Override
    public boolean delete(String storageKey) {
        String normalizedKey = LocalFileDocumentStorageAdapter.validateAndNormalizeStorageKey(storageKey);
        HttpRequest request = signedRequest("DELETE", normalizedKey, EMPTY_PAYLOAD_SHA256)
                .DELETE()
                .build();
        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            return (status >= 200 && status < 300) || status == 404;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException ex) {
            return false;
        }
    }

    @Override
    public boolean exists(String storageKey) {
        String normalizedKey = LocalFileDocumentStorageAdapter.validateAndNormalizeStorageKey(storageKey);
        HttpRequest request = signedRequest("HEAD", normalizedKey, EMPTY_PAYLOAD_SHA256)
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() == 404) {
                return false;
            }
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return true;
            }
            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "DOCUMENT_STORAGE_READ_FAILED",
                    "S3 HEAD failed with status " + response.statusCode() + "."
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to check document.");
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "DOCUMENT_STORAGE_READ_FAILED", "Unable to check document.");
        }
    }

    private HttpRequest.Builder signedRequest(String method, String normalizedKey, String payloadSha256) {
        Instant now = Instant.now(clock);
        String amzDate = AMZ_DATE_FORMAT.format(now);
        String dateStamp = DATE_STAMP_FORMAT.format(now);

        String basePath = endpointUri.getRawPath();
        String prefixPath = (basePath == null || basePath.isEmpty() || "/".equals(basePath))
                ? ""
                : basePath.replaceAll("/+$", "");
        String canonicalUri = prefixPath + "/" + rfc3986EncodeSegment(bucket) + "/" + encodeKeyPath(normalizedKey);
        URI requestUri = URI.create(endpointUri.getScheme() + "://" + formatAuthority(endpointUri) + canonicalUri);
        String hostHeader = formatHostHeader(requestUri);

        String signedHeaders = "host;x-amz-content-sha256;x-amz-date";
        String canonicalHeaders = "host:" + hostHeader + "\n"
                + "x-amz-content-sha256:" + payloadSha256 + "\n"
                + "x-amz-date:" + amzDate + "\n";
        String canonicalRequest = method + "\n"
                + canonicalUri + "\n"
                + "\n"
                + canonicalHeaders + "\n"
                + signedHeaders + "\n"
                + payloadSha256;

        String credentialScope = dateStamp + "/" + region + "/" + SERVICE_NAME + "/" + TERMINATION;
        String stringToSign = ALGORITHM + "\n"
                + amzDate + "\n"
                + credentialScope + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));

        byte[] signingKey = deriveSigningKey(secretKey, dateStamp, region, SERVICE_NAME);
        String signature = HexFormat.of().formatHex(hmacSha256(signingKey, stringToSign));
        String authorization = ALGORITHM
                + " Credential=" + accessKey + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders
                + ", Signature=" + signature;

        return HttpRequest.newBuilder(requestUri)
                .timeout(REQUEST_TIMEOUT)
                .header("x-amz-date", amzDate)
                .header("x-amz-content-sha256", payloadSha256)
                .header("Authorization", authorization);
    }

    private static String encodeKeyPath(String normalizedKey) {
        String[] parts = normalizedKey.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(rfc3986EncodeSegment(parts[i]));
        }
        return sb.toString();
    }

    private static String rfc3986EncodeSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~");
    }

    private static String formatAuthority(URI uri) {
        int port = uri.getPort();
        return port > 0 ? uri.getHost() + ":" + port : uri.getHost();
    }

    private static String formatHostHeader(URI uri) {
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        if (port <= 0) {
            return host;
        }
        boolean isDefaultHttp = "http".equalsIgnoreCase(uri.getScheme()) && port == 80;
        boolean isDefaultHttps = "https".equalsIgnoreCase(uri.getScheme()) && port == 443;
        return (isDefaultHttp || isDefaultHttps) ? host : host + ":" + port;
    }

    static byte[] deriveSigningKey(String secretKey, String dateStamp, String region, String service) {
        byte[] kSecret = ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8);
        byte[] kDate = hmacSha256(kSecret, dateStamp);
        byte[] kRegion = hmacSha256(kDate, region);
        byte[] kService = hmacSha256(kRegion, service);
        return hmacSha256(kService, TERMINATION);
    }

    static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(key, HMAC_SHA256));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HmacSHA256 is unavailable.", ex);
        }
    }

    static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable.", ex);
        }
    }

    private static void closeQuietly(InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
    }
}
