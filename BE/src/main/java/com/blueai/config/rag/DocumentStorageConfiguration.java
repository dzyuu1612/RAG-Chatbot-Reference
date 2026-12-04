package com.blueai.config.rag;

import com.blueai.service.rag.document.DocumentStoragePort;
import com.blueai.service.rag.document.LocalFileDocumentStorageAdapter;
import com.blueai.service.rag.document.S3CompatibleDocumentStorageAdapter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;

@Configuration
public class DocumentStorageConfiguration {

    @Bean
    public DocumentStoragePort documentStoragePort(
            @Value("${app.documents.storage-backend:local}") String storageBackend,
            @Value("${app.documents.storage-dir}") String storageDirectory,
            @Value("${app.documents.s3.endpoint:}") String s3Endpoint,
            @Value("${app.documents.s3.bucket:}") String s3Bucket,
            @Value("${app.documents.s3.region:us-east-1}") String s3Region,
            @Value("${app.documents.s3.access-key:}") String s3AccessKey,
            @Value("${app.documents.s3.secret-key:}") String s3SecretKey
    ) {
        String normalizedBackend = storageBackend == null
                ? "local"
                : storageBackend.trim().toLowerCase(Locale.ROOT);
        return switch (normalizedBackend) {
            case "", "local", "filesystem" -> new LocalFileDocumentStorageAdapter(storageDirectory);
            case "s3" -> new S3CompatibleDocumentStorageAdapter(
                    s3Endpoint,
                    s3Bucket,
                    s3Region,
                    s3AccessKey,
                    s3SecretKey
            );
            default -> throw new IllegalArgumentException(
                    "Unsupported app.documents.storage-backend '" + storageBackend + "'. Expected 'local' or 's3'."
            );
        };
    }
}
