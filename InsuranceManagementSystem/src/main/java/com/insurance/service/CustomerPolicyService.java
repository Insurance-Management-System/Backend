package com.insurance.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.insurance.client.DocumentServiceClient;
import com.insurance.custom_exception.InvalidRequestException;
import com.insurance.custom_exception.ResourceNotFoundException;
import com.insurance.dtos.BuyPolicyRequest;
import com.insurance.dtos.PurchasedPolicyDto;
import com.insurance.entities.Customer;
import com.insurance.entities.CustomerPolicy;
import com.insurance.entities.CustomerPolicyStatus;
import com.insurance.entities.DocumentType;
import com.insurance.entities.KycStatus;
import com.insurance.entities.NotificationCategory;
import com.insurance.entities.NotificationPriority;
import com.insurance.entities.PaymentRecord;
import com.insurance.entities.PaymentStatus;
import com.insurance.entities.Policy;
import com.insurance.repository.CustomerPolicyRepository;
import com.insurance.repository.CustomerRepository;
import com.insurance.repository.PaymentRecordRepository;
import com.insurance.util.IdFormat;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional
public class CustomerPolicyService {

	private final CustomerPolicyRepository customerPolicies;
	private final CustomerRepository customers;
	private final PaymentRecordRepository payments;
	private final PolicyService policyService;
	private final NotificationService notificationService;
	private final DocumentServiceClient documentServiceClient;

	@Transactional(readOnly = true)
	public List<PurchasedPolicyDto> getVisiblePurchases(Long forCustomerUserId) {
		return getVisiblePurchaseEntities(forCustomerUserId).stream().map(this::toDto).toList();
	}

	@Transactional(readOnly = true)
	public List<CustomerPolicy> getVisiblePurchaseEntities(Long forCustomerUserId) {
		return forCustomerUserId == null ? customerPolicies.findAll()
				: customerPolicies.findByCustomer_UserId(forCustomerUserId);
	}

	public PurchasedPolicyDto buyPolicy(BuyPolicyRequest request) {
		Long userId = IdFormat.parseNumericId(request.customerId());
		Long policyId = IdFormat.parseNumericId(request.policyId());
		if (customerPolicies.findByCustomer_UserIdAndPolicy_PolicyId(userId, policyId).isPresent()) {
			throw new InvalidRequestException("Customer already owns this policy");
		}
		Customer customer = customers.findByUserId(userId)
				.orElseThrow(() -> new ResourceNotFoundException("Customer not found for userId: " + userId));
		if (customer.getKycStatus() != KycStatus.VERIFIED) {
			throw new InvalidRequestException("Complete and verify your KYC before purchasing a policy.");
		}
		Policy policy = policyService.findEntityById(policyId);
		requireVerifiedCustomerDocuments(userId, policy);

		LocalDate today = LocalDate.now();
		int termMonths = policy.getTermMonths();
		int intervalMonths = policy.getPaymentIntervalMonths();
		int totalInstallments = Math.max(1, termMonths / intervalMonths);
		BigDecimal premiumAmount = BigDecimal.valueOf(policy.getBasePremium());
		BigDecimal installmentAmount = premiumAmount.divide(BigDecimal.valueOf(totalInstallments), 2, RoundingMode.HALF_UP);

		CustomerPolicy purchase = new CustomerPolicy();
		purchase.setCustomer(customer);
		purchase.setPolicy(policy);
		purchase.setPolicyNumber("POL-" + System.currentTimeMillis());
		purchase.setStartDate(today);
		purchase.setEndDate(today.plusMonths(termMonths));
		purchase.setPremiumAmount(premiumAmount);
		purchase.setCoverageAmount(BigDecimal.valueOf(policy.getCoverageAmount()));
		purchase.setInstallmentAmount(installmentAmount);
		purchase.setTotalInstallments(totalInstallments);
		purchase.setPaidInstallments(0);
		purchase.setMissedInstallments(0);
		// The first installment is materialized immediately below (due today); nextDueDate tracks
		// the *second* installment so the daily scheduler doesn't recreate the first one.
		purchase.setNextDueDate(totalInstallments > 1 ? today.plusMonths(intervalMonths) : null);
		purchase.setStatus(CustomerPolicyStatus.PENDING_PAYMENT);
		CustomerPolicy saved = customerPolicies.save(purchase);

		PaymentRecord payment = new PaymentRecord();
		payment.setPaymentNumber("PAY-" + System.currentTimeMillis());
		payment.setCustomerPolicy(saved);
		payment.setAmount(installmentAmount);
		payment.setPaymentDate(today);
		payment.setDueDate(today);
		payment.setStatus(PaymentStatus.PENDING);
		payments.save(payment);

		notificationService.notifyCustomer(userId, "Policy purchased successfully",
				"You purchased " + policy.getPolicyName() + ". Complete payment to activate claim eligibility.",
				NotificationCategory.POLICY, NotificationPriority.MEDIUM, saved.getPolicyNumber());
		notificationService.notifyAdmin("Customer purchased a policy",
				customer.getName() + " purchased " + policy.getPolicyName() + " (" + saved.getPolicyNumber() + ").",
				NotificationCategory.POLICY, NotificationPriority.MEDIUM, saved.getPolicyNumber());
		return toDto(saved);
	}

	public PurchasedPolicyDto requestCancellation(String purchaseId, Long callerUserId, boolean isAdmin) {
		CustomerPolicy purchase = findPurchase(purchaseId);
		if (!isAdmin && !purchase.getCustomer().getUserId().equals(callerUserId)) {
			throw new InvalidRequestException("You are not allowed to access this policy.");
		}
		if (purchase.getStatus() != CustomerPolicyStatus.ACTIVE) {
			throw new InvalidRequestException("Only an active policy can be requested for cancellation.");
		}
		purchase.setStatus(CustomerPolicyStatus.CANCELLATION_REQUESTED);
		Long userId = purchase.getCustomer().getUserId();
		String customerName = purchase.getCustomer().getName();
		String policyName = purchase.getPolicy().getPolicyName();
		notificationService.notifyCustomer(userId, "Cancellation requested",
				"Your request to cancel " + policyName + " (" + purchase.getPolicyNumber()
						+ ") has been received. Please visit your nearest branch office to complete the closure.",
				NotificationCategory.POLICY, NotificationPriority.MEDIUM, purchase.getPolicyNumber());
		notificationService.notifyAdmin("Policy cancellation requested",
				customerName + " requested cancellation of policy " + purchase.getPolicyNumber() + " (" + policyName + ").",
				NotificationCategory.POLICY, NotificationPriority.MEDIUM, purchase.getPolicyNumber());
		return toDto(purchase);
	}

	public PurchasedPolicyDto confirmCancellation(String purchaseId) {
		CustomerPolicy purchase = findPurchase(purchaseId);
		if (purchase.getStatus() != CustomerPolicyStatus.CANCELLATION_REQUESTED) {
			throw new InvalidRequestException("This policy has no pending cancellation request.");
		}
		purchase.setStatus(CustomerPolicyStatus.CANCELLED);
		notificationService.notifyCustomer(purchase.getCustomer().getUserId(), "Policy cancelled",
				"Your policy " + purchase.getPolicyNumber() + " (" + purchase.getPolicy().getPolicyName()
						+ ") has been cancelled.",
				NotificationCategory.POLICY, NotificationPriority.HIGH, purchase.getPolicyNumber());
		notificationService.notifyAdmin("Policy cancelled",
				"You confirmed cancellation of " + purchase.getCustomer().getName() + "'s policy "
						+ purchase.getPolicyNumber() + ".",
				NotificationCategory.POLICY, NotificationPriority.LOW, purchase.getPolicyNumber());
		return toDto(purchase);
	}

	private CustomerPolicy findPurchase(String purchaseId) {
		return customerPolicies.findById(IdFormat.parseNumericId(purchaseId))
				.orElseThrow(() -> new ResourceNotFoundException("Policy purchase not found: " + purchaseId));
	}

	private void requireVerifiedCustomerDocuments(Long userId, Policy policy) {
		List<DocumentType> requiredDocs = policy.getPurchaseDocumentTypes();
		if (requiredDocs.isEmpty()) {
			return;
		}
		String referenceId = IdFormat.purchaseReferenceId(userId, policy.getPolicyId());
		List<String> verifiedTypes = documentServiceClient.verifiedDocumentTypeNames("POLICY_PURCHASE", referenceId);
		List<String> missing = requiredDocs.stream()
				.map(DocumentType::getName)
				.filter(required -> !verifiedTypes.contains(required.toLowerCase()))
				.toList();
		if (!missing.isEmpty()) {
			throw new InvalidRequestException("Upload and get these purchase documents verified before proceeding to payment: "
					+ String.join(", ", missing));
		}
	}

	public PurchasedPolicyDto toDto(CustomerPolicy p) {
		return new PurchasedPolicyDto("pp" + p.getCustomerPolicyId(), "p" + p.getPolicy().getPolicyId(),
				String.valueOf(p.getCustomer().getUserId()), p.getStartDate().toString(), p.getEndDate().toString(),
				IdFormat.title(p.getStatus().name()), p.getTotalInstallments(), p.getPaidInstallments(),
				p.getNextDueDate() == null ? null : p.getNextDueDate().toString());
	}
}
