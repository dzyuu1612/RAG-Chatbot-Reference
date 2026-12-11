package com.blueai.customer.repository;

import com.blueai.customer.model.CustomerInteraction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomerInteractionRepository extends JpaRepository<CustomerInteraction, String> {

    List<CustomerInteraction> findByCustomerIdOrderByCreatedAtAscIdAsc(String customerId);

    void deleteByCustomerId(String customerId);
}
