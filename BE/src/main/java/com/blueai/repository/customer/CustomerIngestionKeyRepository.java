package com.blueai.repository.customer;

import com.blueai.model.customer.CustomerIngestionKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface CustomerIngestionKeyRepository extends JpaRepository<CustomerIngestionKey, String> {

    List<CustomerIngestionKey> findByOwnerIdOrderByCreatedAtDesc(String ownerId);

    Optional<CustomerIngestionKey> findByIdAndOwnerId(String id, String ownerId);

    Optional<CustomerIngestionKey> findByKeyHashAndActiveTrue(String keyHash);

    Optional<CustomerIngestionKey> findByEmbedPublicKeyAndActiveTrue(String embedPublicKey);

    Optional<CustomerIngestionKey> findByEmbedPublicKey(String embedPublicKey);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update CustomerIngestionKey k
            set k.lastUsedAt = :now
            where k.id = :id
              and (k.lastUsedAt is null or k.lastUsedAt < :staleBefore)
            """)
    int touchLastUsedAtIfStale(
            @Param("id") String id,
            @Param("now") Instant now,
            @Param("staleBefore") Instant staleBefore
    );
}
