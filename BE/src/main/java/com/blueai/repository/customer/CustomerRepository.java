package com.blueai.repository.customer;

import com.blueai.model.customer.Customer;
import com.blueai.model.customer.CustomerLeadStatus;
import com.blueai.model.customer.CustomerSourceChannel;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CustomerRepository extends JpaRepository<Customer, String> {

    Optional<Customer> findByIdAndOwnerId(String id, String ownerId);

    Optional<Customer> findFirstByOwnerIdAndExternalIdOrderByUpdatedAtDesc(String ownerId, String externalId);

    Optional<Customer> findFirstByOwnerIdAndEmailIgnoreCaseOrderByUpdatedAtDesc(String ownerId, String email);

    Optional<Customer> findFirstByOwnerIdAndPhoneInOrderByUpdatedAtDesc(String ownerId, Collection<String> phones);

    Optional<Customer> findFirstByOwnerIdAndSourceSessionIdOrderByUpdatedAtDesc(String ownerId, String sourceSessionId);

    @Query("""
            select c from Customer c
            where c.ownerId = :ownerId
              and (:leadStatus is null or c.leadStatus = :leadStatus)
              and (:sourceChannel is null or c.sourceChannel = :sourceChannel)
              and (:qPattern is null
                   or lower(coalesce(c.fullName, '')) like :qPattern
                   or lower(coalesce(c.email, '')) like :qPattern
                   or lower(coalesce(c.phone, '')) like :qPattern
                   or lower(coalesce(c.company, '')) like :qPattern
                   or lower(coalesce(c.country, '')) like :qPattern
                   or lower(coalesce(c.externalId, '')) like :qPattern
                   or lower(coalesce(c.lastMessagePreview, '')) like :qPattern)
            order by c.updatedAt desc, c.createdAt desc
            """)
    Page<Customer> searchCustomers(
            @Param("ownerId") String ownerId,
            @Param("qPattern") String qPattern,
            @Param("leadStatus") CustomerLeadStatus leadStatus,
            @Param("sourceChannel") CustomerSourceChannel sourceChannel,
            Pageable pageable
    );

    long countByOwnerId(String ownerId);

    long countByOwnerIdAndSourceChannel(String ownerId, CustomerSourceChannel sourceChannel);

    long countByOwnerIdAndSourceChannelIn(String ownerId, Collection<CustomerSourceChannel> sourceChannels);

    long countByOwnerIdAndLeadStatus(String ownerId, CustomerLeadStatus leadStatus);

    @Query("""
            select count(c) from Customer c
            where c.ownerId = :ownerId
              and ((c.email is not null and trim(c.email) <> '')
                or (c.phone is not null and trim(c.phone) <> ''))
            """)
    long countWithVerifiedContact(@Param("ownerId") String ownerId);

    List<Customer> findByRetentionExpiresAtBeforeOrderByRetentionExpiresAtAsc(Instant cutoff, Pageable pageable);
}
