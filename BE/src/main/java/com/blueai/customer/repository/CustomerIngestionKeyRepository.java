package com.blueai.customer.repository;

import com.blueai.customer.model.CustomerIngestionKey;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CustomerIngestionKeyRepository extends JpaRepository<CustomerIngestionKey, String> {

    List<CustomerIngestionKey> findByOwnerIdOrderByCreatedAtDesc(String ownerId);

    Optional<CustomerIngestionKey> findByIdAndOwnerId(String id, String ownerId);

    Optional<CustomerIngestionKey> findByKeyHashAndActiveTrue(String keyHash);

    Optional<CustomerIngestionKey> findByEmbedPublicKeyAndActiveTrue(String embedPublicKey);

    Optional<CustomerIngestionKey> findByEmbedPublicKey(String embedPublicKey);
}
