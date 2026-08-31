package com.insurance.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.insurance.custom_exception.InvalidRequestException;
import com.insurance.custom_exception.ResourceNotFoundException;
import com.insurance.dtos.DocumentTypeDto;
import com.insurance.dtos.PolicyDto;
import com.insurance.dtos.PolicyWriteRequest;
import com.insurance.entities.Category;
import com.insurance.entities.DocumentType;
import com.insurance.entities.DurationUnit;
import com.insurance.entities.NotificationCategory;
import com.insurance.entities.NotificationPriority;
import com.insurance.entities.Policy;
import com.insurance.entities.PolicyDocumentRequirement;
import com.insurance.entities.PolicyFeature;
import com.insurance.entities.PolicyStatus;
import com.insurance.repository.CategoryRepository;
import com.insurance.repository.CustomerPolicyRepository;
import com.insurance.repository.DocumentTypeRepository;
import com.insurance.repository.PolicyRepository;
import com.insurance.util.IdFormat;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional
public class PolicyService {

	private final PolicyRepository policies;
	private final CategoryRepository categories;
	private final DocumentTypeRepository documentTypes;
	private final CustomerPolicyRepository customerPolicies;
	private final NotificationService notificationService;

	@Transactional(readOnly = true)
	public List<PolicyDto> getAllPolicies(Long forCustomerUserId) {
		if (forCustomerUserId == null) {
			return policies.findAll().stream().map(p -> toDto(p, null)).toList();
		}
		// Customers should only discover ACTIVE plans for new purchases, but must keep seeing
		// a plan they already own even after an admin deactivates it (soft delete never revokes
		// existing coverage).
		java.util.Set<Long> ownedPolicyIds = customerPolicies.findByCustomer_UserId(forCustomerUserId).stream()
				.map(cp -> cp.getPolicy().getPolicyId())
				.collect(java.util.stream.Collectors.toSet());
		return policies.findAll().stream()
				.filter(p -> p.getStatus() == PolicyStatus.ACTIVE || ownedPolicyIds.contains(p.getPolicyId()))
				.map(p -> toDto(p, forCustomerUserId))
				.toList();
	}

	@Transactional(readOnly = true)
	public Policy findEntityById(Long id) {
		return policies.findById(id).orElseThrow(() -> new ResourceNotFoundException("Policy not found: " + id));
	}

	public PolicyDto savePolicy(PolicyWriteRequest request) {
		boolean isNew = request.id() == null || request.id().isBlank();
		Policy policy = isNew
				? new Policy()
				: policies.findById(IdFormat.parseNumericId(request.id()))
						.orElseThrow(() -> new ResourceNotFoundException("Policy not found: " + request.id()));
		Category category = categories.findById(IdFormat.parseNumericId(request.categoryId()))
				.orElseThrow(() -> new ResourceNotFoundException("Category not found: " + request.categoryId()));
		policy.setCategory(category);
		policy.setPolicyName(request.name());
		policy.setDescription(request.description());
		policy.setBasePremium(request.premium());
		policy.setCoverageAmount(request.coverage());
		policy.setMinAge(18);
		policy.setMaxAge(75);
		DurationUnit unit = parseDurationUnit(request.durationUnit());
		policy.setDurationValue(request.durationValue());
		policy.setDurationUnit(unit);
		int months = unit == DurationUnit.YEARS ? request.durationValue() * 12 : request.durationValue();
		if (request.paymentIntervalMonths() > months) {
			throw new InvalidRequestException("Payment interval cannot be longer than the policy term.");
		}
		policy.setPaymentIntervalMonths(request.paymentIntervalMonths());
		policy.setMinDurationMonths(months);
		policy.setMaxDurationMonths(months);
		if (isNew) {
			policy.setStatus(PolicyStatus.ACTIVE);
		}

		policy.getDocumentRequirements().clear();
		for (Long typeId : distinctIds(request.purchaseDocumentTypeIds(), request.claimDocumentTypeIds())) {
			DocumentType type = documentTypes.findById(typeId)
					.orElseThrow(() -> new ResourceNotFoundException("Document type not found: " + typeId));
			PolicyDocumentRequirement requirement = new PolicyDocumentRequirement();
			requirement.setPolicy(policy);
			requirement.setDocumentType(type);
			policy.getDocumentRequirements().add(requirement);
		}

		policy.getFeatures().clear();
		for (String benefit : request.benefits() == null ? List.<String>of() : request.benefits()) {
			PolicyFeature feature = new PolicyFeature();
			feature.setPolicy(policy);
			feature.setFeatureName("Benefit");
			feature.setFeatureValue(benefit);
			policy.getFeatures().add(feature);
		}
		Policy saved = policies.save(policy);
		notificationService.notifyAdmin(isNew ? "Policy created" : "Policy updated",
				"You " + (isNew ? "created" : "updated") + " the policy plan \"" + saved.getPolicyName() + "\".",
				NotificationCategory.POLICY, NotificationPriority.LOW, "p" + saved.getPolicyId());
		return toDto(saved, null);
	}

	public void deletePolicy(String id) {
		// Policy plans are never hard-deleted: existing customers must keep access to plans they
		// already purchased, and historical payments/claims must keep a valid reference. "Delete"
		// from the admin's perspective just means new customers can no longer buy it.
		setActive(id, false);
	}

	public PolicyDto setActive(String id, boolean active) {
		Policy policy = policies.findById(IdFormat.parseNumericId(id))
				.orElseThrow(() -> new ResourceNotFoundException("Policy not found: " + id));
		policy.setStatus(active ? PolicyStatus.ACTIVE : PolicyStatus.INACTIVE);
		Policy saved = policies.save(policy);
		notificationService.notifyAdmin(active ? "Policy reactivated" : "Policy marked inactive",
				"You " + (active ? "reactivated" : "marked inactive") + " the policy plan \"" + saved.getPolicyName() + "\".",
				NotificationCategory.POLICY, NotificationPriority.LOW, "p" + saved.getPolicyId());
		return toDto(saved, null);
	}

	@Transactional(readOnly = true)
	public PolicyDto toDto(Policy p, Long forCustomerUserId) {
		List<DocumentTypeDto> purchaseDocs = p.getPurchaseDocumentTypes().stream().map(this::toDocumentTypeDto).toList();
		List<DocumentTypeDto> claimDocs = p.getClaimDocumentTypes().stream().map(this::toDocumentTypeDto).toList();
		String referenceId = forCustomerUserId == null ? null : IdFormat.purchaseReferenceId(forCustomerUserId, p.getPolicyId());
		String durationLabel = p.getDurationValue() + " " + (p.getDurationUnit() == DurationUnit.YEARS
				? (p.getDurationValue() == 1 ? "Year" : "Years")
				: (p.getDurationValue() == 1 ? "Month" : "Months"));
		double installmentAmount = java.math.BigDecimal.valueOf(p.getBasePremium())
				.divide(java.math.BigDecimal.valueOf(p.getTotalInstallments()), 2, java.math.RoundingMode.HALF_UP)
				.doubleValue();
		return new PolicyDto("p" + p.getPolicyId(), p.getPolicyName(),
				p.getCategory() == null ? "General" : p.getCategory().getCategoryName(), p.getCoverageAmount(),
				p.getBasePremium(), durationLabel, p.getDurationValue(),
				p.getDurationUnit() == null ? null : p.getDurationUnit().name(), p.getPaymentIntervalMonths(),
				p.getPaymentFrequencyLabel(), installmentAmount, p.getDescription(),
				p.getFeatures().stream().map(PolicyFeature::getFeatureValue).toList(), purchaseDocs, claimDocs,
				referenceId, p.getStatus() == PolicyStatus.ACTIVE);
	}

	private DocumentTypeDto toDocumentTypeDto(DocumentType t) {
		return new DocumentTypeDto(String.valueOf(t.getDocumentTypeId()), t.getName(), t.getCategory().name(), t.isActive());
	}

	private DurationUnit parseDurationUnit(String value) {
		try {
			return DurationUnit.valueOf(value.toUpperCase());
		} catch (IllegalArgumentException ex) {
			throw new InvalidRequestException("Invalid duration unit: " + value);
		}
	}

	private List<Long> distinctIds(List<Long> a, List<Long> b) {
		List<Long> merged = new java.util.ArrayList<>();
		if (a != null) merged.addAll(a);
		if (b != null) merged.addAll(b);
		return merged.stream().filter(java.util.Objects::nonNull).distinct().toList();
	}
}
