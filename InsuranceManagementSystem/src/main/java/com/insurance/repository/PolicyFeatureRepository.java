package com.insurance.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.insurance.entities.PolicyFeature;

@Repository
public interface PolicyFeatureRepository extends JpaRepository<PolicyFeature, Long> {
}
