package com.insurance.payment;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentTransactionRepository extends JpaRepository<PaymentTransaction, Long> {
	Optional<PaymentTransaction> findByPaymentNumber(String paymentNumber);
	List<PaymentTransaction> findByCustomerIdOrderByCreatedAtDesc(Long customerId);
	boolean existsByCustomerIdAndStatus(Long customerId, PaymentStatus status);
}
