package com.insurance.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.insurance.entities.Policy;

@Repository
public interface PolicyRepository extends JpaRepository<Policy, Long> {

	List<Policy> findByCategory_CategoryId(Long categoryId);
}
