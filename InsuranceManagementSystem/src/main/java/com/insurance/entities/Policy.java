package com.insurance.entities;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Positive;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

@Table(name = "policies")
@Getter
@Setter
@ToString
@Entity
@NoArgsConstructor
@AllArgsConstructor
public class Policy {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "policy_id", nullable = false)
	private Long policyId;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "category_id")
	@ToString.Exclude
	private Category category;

	@OneToMany(
	        mappedBy = "policy",
	        cascade = CascadeType.ALL,
	        orphanRemoval = true
	)
	@JsonIgnore
	@ToString.Exclude
	private List<PolicyFeature> features = new ArrayList<>();

	@OneToMany(
	        mappedBy = "policy",
	        cascade = CascadeType.ALL,
	        orphanRemoval = true
	)
	@JsonIgnore
	@ToString.Exclude
	private List<PolicyDocumentRequirement> documentRequirements = new ArrayList<>();

	@OneToMany(mappedBy = "policy")
	@JsonIgnore
	@ToString.Exclude
	private List<CustomerPolicy> customerPolicies = new ArrayList<>();

	@Column(length = 150, name = "policy_name", nullable = false)
	private String policyName;

	@Column(nullable = false)
	private String description;

	@Column(name = "base_premium", nullable = false)
	@Positive
	private Double basePremium;

	@Column(name = "coverage_amount", nullable = false)
	@Positive
	private Double coverageAmount;

	@Column(name = "min_age", nullable = false)
	private Integer minAge;

	@Column(name = "max_age", nullable = false)
	private Integer maxAge;

	@Column(name = "min_duration_months", nullable = false)
	private Integer minDurationMonths;

	@Column(name = "max_duration_months", nullable = false)
	private Integer maxDurationMonths;

	@Column(name = "duration_value", nullable = false)
	private Integer durationValue;

	@Enumerated(EnumType.STRING)
	@Column(name = "duration_unit", nullable = false, length = 10)
	private DurationUnit durationUnit;

	@Column(name = "payment_interval_months", nullable = false)
	private Integer paymentIntervalMonths;

	@Enumerated(EnumType.STRING)
	private PolicyStatus status;

	@CreationTimestamp
	@Column(name = "created_at")
	private LocalDateTime createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at")
	private LocalDateTime updatedAt;

	public List<DocumentType> getPurchaseDocumentTypes() {
		return documentRequirements.stream()
				.map(PolicyDocumentRequirement::getDocumentType)
				.filter(type -> type.getCategory() == DocumentCategory.PURCHASE)
				.toList();
	}

	public List<DocumentType> getClaimDocumentTypes() {
		return documentRequirements.stream()
				.map(PolicyDocumentRequirement::getDocumentType)
				.filter(type -> type.getCategory() == DocumentCategory.CLAIM)
				.toList();
	}

	public int getTermMonths() {
		return durationUnit == DurationUnit.YEARS ? durationValue * 12 : durationValue;
	}

	public int getTotalInstallments() {
		return Math.max(1, getTermMonths() / paymentIntervalMonths);
	}

	public String getPaymentFrequencyLabel() {
		return switch (paymentIntervalMonths) {
			case 1 -> "Month";
			case 3 -> "Quarter";
			case 6 -> "Half-Year";
			case 12 -> "Year";
			default -> paymentIntervalMonths + " Months";
		};
	}
}
