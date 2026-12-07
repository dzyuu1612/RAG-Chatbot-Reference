package com.blueai.product.repository;

import com.blueai.product.model.Product;
import org.springframework.data.jpa.repository.*;
import java.time.Instant;

public interface ProductRepository extends JpaRepository<Product, String>, JpaSpecificationExecutor<Product> {
    public long countByAvailableTrue();
    public Product findFirstByOrderBySyncedAtDesc();
    public Product findFirstByAvailableTrueAndSourceBaseUrlAndSourceEnvironmentOrderBySyncedAtDesc(
            String sourceBaseUrl, String sourceEnvironment);
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Product p set p.available = false where p.snapshotId is null or p.snapshotId <> :snapshotId")
    public int deactivateOtherSnapshots(String snapshotId);
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Product p set p.available = false where p.syncedAt <> :syncedAt")
    public int deactivateOlder(Instant syncedAt);
}
