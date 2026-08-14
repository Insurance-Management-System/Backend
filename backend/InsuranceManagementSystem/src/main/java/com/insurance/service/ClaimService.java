package com.insurance.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.insurance.client.DocumentServiceClient;
import com.insurance.custom_exception.InvalidRequestException;
import com.insurance.custom_exception.ResourceNotFoundException;
import com.insurance.dtos.ClaimDraftRequest;
import com.insurance.dtos.ClaimDto;
import com.insurance.dtos.ClaimSubmitRequest;
import com.insurance.entities.Claim;
import com.insurance.entities.ClaimStatus;
import com.insurance.entities.CustomerPolicy;
import com.insurance.entities.CustomerPolicyStatus;
import com.insurance.entities.DocumentType;
import com.insurance.entities.NotificationCategory;
import com.insurance.entities.NotificationPriority;
import com.insurance.entities.PaymentStatus;
import com.insurance.entities.Policy;
import com.insurance.repository.ClaimRepository;
import com.insurance.repository.CustomerPolicyRepository;
import com.insurance.repository.PaymentRecordRepository;
import com.insurance.util.IdFormat;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional
public class ClaimService {

	// Coverage is only actually "in force" in these states - PENDING_PAYMENT means the very first
	// premium was never paid (cover never began), LAPSED/EXPIRED/CANCELLED mean cover has ended.
	private static final List<CustomerPolicyStatus> IN_FORCE_FOR_CLAIMS = List.of(CustomerPolicyStatus.ACTIVE,
			CustomerPolicyStatus.PAYMENT_DUE, CustomerPolicyStatus.GRACE_PERIOD,
			CustomerPolicyStatus.CANCELLATION_REQUESTED);

	private static final List<PaymentStatus> UNPAID_STATUSES = List.of(PaymentStatus.PENDING, PaymentStatus.OVERDUE);

	private final ClaimRepository claims;
	private final CustomerPolicyRepository customerPolicies;
	private final PaymentRecordRepository payments;
	private final NotificationService notificationService;
	private final DocumentServiceClient documentServiceClient;

	@Transactional(readOnly = true)
	public List<ClaimDto> getVisibleClaims(Long forCustomerUserId, boolean isAdmin) {
		return claims.findAll().stream()
				.filter(claim -> isAdmin ? claim.getStatus() != ClaimStatus.DRAFT
						: forCustomerUserId.equals(claim.getCustomerPolicy().getCustomer().getUserId()))
				.sorted(Comparator.comparing(Claim::getSubmittedDate).reversed())
				.map(this::toDto)
				.toList();
	}

	public ClaimDto createDraft(ClaimDraftRequest request) {
		Long userId = IdFormat.parseNumericId(request.customerId());
		Long policyId = IdFormat.parseNumericId(request.policyId());
		CustomerPolicy purchase = customerPolicies.findByCustomer_UserIdAndPolicy_PolicyId(userId, policyId)
				.orElseThrow(() -> new ResourceNotFoundException("Active policy purchase not found"));
		if (!IN_FORCE_FOR_CLAIMS.contains(purchase.getStatus())) {
			throw new InvalidRequestException(
					"Claims cannot be filed while this policy is " + purchase.getStatus().name().toLowerCase().replace('_', ' ') + ".");
		}
		// Even while the policy is still ACTIVE/PAYMENT_DUE/GRACE_PERIOD (i.e. before it would
		// actually lapse or expire), any premium owed on THIS specific policy blocks new claims.
		if (payments.existsByCustomerPolicy_CustomerPolicyIdAndStatusIn(purchase.getCustomerPolicyId(), UNPAID_STATUSES)) {
			notificationService.notifyCustomer(userId, "Claim submission blocked",
					"Claim submission for " + purchase.getPolicy().getPolicyName()
							+ " is blocked because this policy has pending premium payments. Please clear all pending premium payments before submitting a claim.",
					NotificationCategory.CLAIM, NotificationPriority.HIGH, purchase.getPolicyNumber());
			throw new InvalidRequestException(
					"You cannot file a claim for this policy because it has pending premium payments. Please clear all pending premium payments before submitting a claim.");
		}
		Claim claim = new Claim();
		claim.setClaimNumber("CLM-" + System.currentTimeMillis());
		claim.setCustomerPolicy(purchase);
		claim.setClaimAmount(BigDecimal.ZERO);
		claim.setClaimReason("");
		claim.setStatus(ClaimStatus.DRAFT);
		claim.setSubmittedDate(LocalDateTime.now());
		return toDto(claims.save(claim));
	}

	public ClaimDto submit(String claimId, ClaimSubmitRequest request) {
		Claim claim = findClaim(claimId);
		if (claim.getStatus() != ClaimStatus.DRAFT) {
			throw new InvalidRequestException("This claim has already been submitted.");
		}
		Policy policy = claim.getCustomerPolicy().getPolicy();
		if (request.amount() > policy.getCoverageAmount()) {
			throw new InvalidRequestException("Claim amount cannot exceed policy coverage");
		}
		List<DocumentType> requiredDocs = policy.getClaimDocumentTypes();
		if (!requiredDocs.isEmpty()) {
			List<String> uploadedTypes = documentServiceClient.uploadedDocumentTypeNames("CLAIM",
					IdFormat.claimReferenceId(claim.getClaimId()));
			List<String> missing = requiredDocs.stream()
					.map(DocumentType::getName)
					.filter(name -> !uploadedTypes.contains(name.toLowerCase()))
					.toList();
			if (!missing.isEmpty()) {
				throw new InvalidRequestException("Upload these claim documents before submitting: " + String.join(", ", missing));
			}
		}
		claim.setClaimAmount(BigDecimal.valueOf(request.amount()));
		claim.setClaimReason(request.reason());
		claim.setStatus(ClaimStatus.SUBMITTED);
		claim.setSubmittedDate(LocalDateTime.now());
		Long userId = claim.getCustomerPolicy().getCustomer().getUserId();
		String customerName = claim.getCustomerPolicy().getCustomer().getName();
		notificationService.notifyCustomer(userId, "Claim submitted",
				"Your claim for " + policy.getPolicyName() + " is pending admin review.", NotificationCategory.CLAIM,
				NotificationPriority.MEDIUM, claim.getClaimNumber());
		notificationService.notifyAdmin("New claim submitted",
				customerName + " filed a claim of " + request.amount() + " for " + policy.getPolicyName() + ".",
				NotificationCategory.CLAIM, NotificationPriority.MEDIUM, claim.getClaimNumber());
		return toDto(claim);
	}

	public ClaimDto setStatus(String claimId, String status) {
		Claim claim = findClaim(claimId);
		ClaimStatus parsed = ClaimStatus.valueOf(status.toUpperCase());
		claim.setStatus(parsed);
		Long userId = claim.getCustomerPolicy().getCustomer().getUserId();
		String customerName = claim.getCustomerPolicy().getCustomer().getName();
		String policyName = claim.getCustomerPolicy().getPolicy().getPolicyName();
		if (parsed == ClaimStatus.APPROVED) {
			claim.setApprovedDate(LocalDateTime.now());
			notificationService.notifyCustomer(userId, "Claim approved",
					"Your claim for " + policyName + " has been approved and will be settled shortly.",
					NotificationCategory.CLAIM, NotificationPriority.HIGH, claim.getClaimNumber());
			notificationService.notifyAdmin("Claim approved",
					"You approved " + customerName + "'s claim " + claim.getClaimNumber() + " for " + policyName + ".",
					NotificationCategory.CLAIM, NotificationPriority.LOW, claim.getClaimNumber());
		}
		if (parsed == ClaimStatus.REJECTED) {
			claim.setRejectedDate(LocalDateTime.now());
			notificationService.notifyCustomer(userId, "Claim rejected",
					"Your claim for " + policyName + " was rejected. Contact support for details.",
					NotificationCategory.CLAIM, NotificationPriority.HIGH, claim.getClaimNumber());
			notificationService.notifyAdmin("Claim rejected",
					"You rejected " + customerName + "'s claim " + claim.getClaimNumber() + " for " + policyName + ".",
					NotificationCategory.CLAIM, NotificationPriority.LOW, claim.getClaimNumber());
		}
		if (parsed == ClaimStatus.SETTLED) {
			notificationService.notifyCustomer(userId, "Claim settled",
					"Your claim for " + policyName + " has been settled successfully.", NotificationCategory.CLAIM,
					NotificationPriority.HIGH, claim.getClaimNumber());
			notificationService.notifyAdmin("Claim payment processed",
					customerName + "'s claim " + claim.getClaimNumber() + " for " + policyName + " has been settled.",
					NotificationCategory.CLAIM, NotificationPriority.MEDIUM, claim.getClaimNumber());
		}
		return toDto(claim);
	}

	@Transactional(readOnly = true)
	public Long resolveOwnerUserId(String claimId) {
		return findClaim(claimId).getCustomerPolicy().getCustomer().getUserId();
	}

	private Claim findClaim(String claimId) {
		return claims.findById(IdFormat.parseNumericId(claimId))
				.orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + claimId));
	}

	private ClaimDto toDto(Claim c) {
		CustomerPolicy cp = c.getCustomerPolicy();
		return new ClaimDto("CLM-" + c.getClaimId(), String.valueOf(cp.getCustomer().getUserId()),
				"p" + cp.getPolicy().getPolicyId(), c.getClaimAmount().doubleValue(), c.getClaimReason(),
				IdFormat.title(c.getStatus().name()), c.getSubmittedDate().toLocalDate().toString(),
				IdFormat.claimReferenceId(c.getClaimId()));
	}
}
