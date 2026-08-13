package com.insurance.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.insurance.custom_exception.ResourceNotFoundException;
import com.insurance.dtos.PaymentDto;
import com.insurance.entities.CustomerPolicy;
import com.insurance.entities.CustomerPolicyStatus;
import com.insurance.entities.NotificationCategory;
import com.insurance.entities.NotificationPriority;
import com.insurance.entities.PaymentRecord;
import com.insurance.entities.PaymentStatus;
import com.insurance.repository.PaymentRecordRepository;
import com.insurance.util.IdFormat;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional
public class PaymentRecordService {

	private final PaymentRecordRepository payments;
	private final NotificationService notificationService;

	@Transactional(readOnly = true)
	public List<PaymentDto> getVisiblePayments(Long forCustomerUserId) {
		List<PaymentRecord> visible = forCustomerUserId == null ? payments.findAll()
				: payments.findByCustomerPolicy_Customer_UserId(forCustomerUserId);
		return visible.stream()
				.sorted(Comparator.comparing((PaymentRecord p) -> p.getPaymentDate() != null ? p.getPaymentDate() : p.getDueDate())
						.reversed())
				.map(this::toDto)
				.toList();
	}

	@Transactional(readOnly = true)
	public Long resolveOwnerUserId(String paymentNumber) {
		return findPayment(paymentNumber).getCustomerPolicy().getCustomer().getUserId();
	}

	public PaymentDto pay(String paymentNumber) {
		PaymentRecord payment = findPayment(paymentNumber);
		CustomerPolicy customerPolicy = payment.getCustomerPolicy();

		// Real-world premium recovery rule: a customer cannot selectively pay only the newest
		// missed installment while older ones remain outstanding - every pending/overdue
		// installment for this policy must be cleared together in one transaction.
		List<PaymentRecord> unpaid = payments.findByCustomerPolicy_CustomerPolicyIdAndStatusInOrderByDueDateAsc(
				customerPolicy.getCustomerPolicyId(), List.of(PaymentStatus.PENDING, PaymentStatus.OVERDUE));
		if (unpaid.isEmpty()) {
			unpaid = List.of(payment);
		}
		LocalDate today = LocalDate.now();
		BigDecimal totalPaid = BigDecimal.ZERO;
		for (PaymentRecord installment : unpaid) {
			installment.setStatus(PaymentStatus.PAID);
			installment.setPaymentDate(today);
			totalPaid = totalPaid.add(installment.getAmount());
		}

		boolean wasArrears = unpaid.size() > 1;
		customerPolicy.setPaidInstallments(
				(customerPolicy.getPaidInstallments() == null ? 0 : customerPolicy.getPaidInstallments()) + unpaid.size());
		customerPolicy.setMissedInstallments(0);
		customerPolicy.setStatus(CustomerPolicyStatus.ACTIVE);

		Long userId = customerPolicy.getCustomer().getUserId();
		String policyLabel = customerPolicy.getPolicy().getPolicyName() + " (" + customerPolicy.getPolicyNumber() + ")";
		if (wasArrears) {
			notificationService.notifyCustomer(userId, "Policy restored",
					"Your payment of " + totalPaid + " covering " + unpaid.size()
							+ " pending premium installments for " + policyLabel
							+ " was successful. Your policy has been restored to active status.",
					NotificationCategory.PAYMENT, NotificationPriority.HIGH, policyLabel);
		} else {
			notificationService.notifyCustomer(userId, "Payment successful",
					"Premium payment " + payment.getPaymentNumber() + " has been completed.", NotificationCategory.PAYMENT,
					NotificationPriority.MEDIUM, payment.getPaymentNumber());
		}
		return toDto(payment);
	}

	public PaymentDto fail(String paymentNumber) {
		PaymentRecord payment = findPayment(paymentNumber);
		payment.setStatus(PaymentStatus.FAILED);
		payment.setPaymentDate(LocalDate.now());
		Long userId = payment.getCustomerPolicy().getCustomer().getUserId();
		String customerName = payment.getCustomerPolicy().getCustomer().getName();
		notificationService.notifyCustomer(userId, "Payment failed",
				"Premium payment " + payment.getPaymentNumber() + " failed. Please retry.", NotificationCategory.PAYMENT,
				NotificationPriority.HIGH, payment.getPaymentNumber());
		notificationService.notifyAdmin("Payment failed",
				customerName + "'s premium payment " + payment.getPaymentNumber() + " failed.",
				NotificationCategory.PAYMENT, NotificationPriority.MEDIUM, payment.getPaymentNumber());
		return toDto(payment);
	}

	private PaymentRecord findPayment(String paymentNumber) {
		return payments.findByPaymentNumber(paymentNumber)
				.orElseThrow(() -> new ResourceNotFoundException("Payment not found: " + paymentNumber));
	}

	public PaymentDto toDto(PaymentRecord p) {
		CustomerPolicy cp = p.getCustomerPolicy();
		String date = p.getPaymentDate() != null ? p.getPaymentDate().toString()
				: p.getDueDate() != null ? p.getDueDate().toString() : null;
		return new PaymentDto(p.getPaymentNumber(), String.valueOf(cp.getCustomer().getUserId()),
				"p" + cp.getPolicy().getPolicyId(), String.valueOf(cp.getCustomerPolicyId()),
				p.getAmount().doubleValue(), date, IdFormat.title(p.getStatus().name()),
				p.getDueDate() == null ? null : p.getDueDate().toString());
	}
}
