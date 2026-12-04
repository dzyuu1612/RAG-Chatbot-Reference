package com.blueai.repository.customer;

import com.blueai.model.customer.CustomerPiiAuditLog;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomerPiiAuditLogRepository extends JpaRepository<CustomerPiiAuditLog, String> {

    List<CustomerPiiAuditLog> findByOwnerIdAndCustomerIdOrderByCreatedAtDescIdDesc(
            String ownerId,
            String customerId,
            Pageable pageable
    );

    List<CustomerPiiAuditLog> findByOwnerIdOrderByCreatedAtDescIdDesc(
            String ownerId,
            Pageable pageable
    );

    void deleteByOwnerId(String ownerId);
}
