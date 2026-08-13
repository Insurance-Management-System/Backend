package com.insurance.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.insurance.entities.PaymentRecord;
import com.insurance.entities.PaymentStatus;

@Repository
public interface PaymentRecordRepository extends JpaRepository<PaymentRecord, Long> {
	List<PaymentRecord> findByCustomerPolicy_Customer_UserId(Long userId);
	Optional<PaymentRecord> findByPaymentNumber(String paymentNumber);
	boolean existsByCustomerPolicy_Customer_UserIdAndStatus(Long userId, PaymentStatus status);
	boolean existsByCustomerPolicy_Customer_UserIdAndStatusNot(Long userId, PaymentStatus status);
	boolean existsByCustomerPolicy_Customer_UserIdAndCustomerPolicy_Policy_Category_CategoryIdAndStatusNot(
			Long userId, Long categoryId, PaymentStatus status);
	void deleteByCustomerPolicy_Customer_UserId(Long userId);
	Optional<PaymentRecord> findFirstByCustomerPolicy_CustomerPolicyIdAndStatusOrderByDueDateDesc(
			Long customerPolicyId, PaymentStatus status);
	List<PaymentRecord> findByCustomerPolicy_CustomerPolicyIdAndStatusInOrderByDueDateAsc(Long customerPolicyId,
			List<PaymentStatus> statuses);
	Optional<PaymentRecord> findFirstByCustomerPolicy_CustomerPolicyIdAndStatusInOrderByDueDateAsc(
			Long customerPolicyId, List<PaymentStatus> statuses);
	boolean existsByCustomerPolicy_CustomerPolicyIdAndStatusIn(Long customerPolicyId, List<PaymentStatus> statuses);
}
