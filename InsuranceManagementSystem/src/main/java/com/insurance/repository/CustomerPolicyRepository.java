package com.insurance.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.insurance.entities.CustomerPolicy;
import com.insurance.entities.CustomerPolicyStatus;

@Repository
public interface CustomerPolicyRepository extends JpaRepository<CustomerPolicy, Long> {
	List<CustomerPolicy> findByCustomer_UserId(Long userId);
	Optional<CustomerPolicy> findByCustomer_UserIdAndPolicy_PolicyId(Long userId, Long policyId);
	List<CustomerPolicy> findByStatusIn(List<CustomerPolicyStatus> statuses);
}
