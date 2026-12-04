package com.blueai.repository.customer;

import com.blueai.model.customer.CustomerInteraction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomerInteractionRepository extends JpaRepository<CustomerInteraction, String> {

    List<CustomerInteraction> findByCustomerIdOrderByCreatedAtAscIdAsc(String customerId);

    long countByCustomerId(String customerId);

    void deleteByCustomerId(String customerId);
}
