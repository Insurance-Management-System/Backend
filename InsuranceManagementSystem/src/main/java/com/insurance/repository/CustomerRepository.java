package com.insurance.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.insurance.entities.Customer;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long> {

	Optional<Customer> findByUserId(Long userId);

	boolean existsByAadhaar(String aadhaar);

	boolean existsByPan(String pan);

	boolean existsByUserId(Long userId);

	void deleteByUserId(Long userId);
}
