package com.insurance.service.impl;

import java.time.LocalDate;
import java.util.List;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.insurance.entities.CustomerPolicy;
import com.insurance.entities.CustomerPolicyStatus;
import com.insurance.entities.NotificationCategory;
import com.insurance.entities.NotificationPriority;
import com.insurance.entities.PaymentRecord;
import com.insurance.entities.PaymentStatus;
import com.insurance.repository.CustomerPolicyRepository;
import com.insurance.repository.PaymentRecordRepository;
import com.insurance.service.NotificationService;

import lombok.RequiredArgsConstructor;

/**
 * Daily premium/policy lifecycle engine. Installments are materialized on a fixed calendar
 * cadence (their due dates keep advancing whether or not the previous one was paid), decoupled
 * from payment - this is what lets the engine correctly detect "N consecutive missed intervals"
 * instead of just "N days late on a single installment".
 */
@Component
@RequiredArgsConstructor
public class PolicyLifecycleScheduler {

	private static final int REMINDER_WINDOW_DAYS = 7;
	private static final int GRACE_PERIOD_DAYS = 15;
	private static final int CONSECUTIVE_MISS_LIMIT = 3;
	private static final int EXPIRING_SOON_WINDOW_DAYS = 30;

	private static final List<CustomerPolicyStatus> IN_FORCE_STATUSES = List.of(CustomerPolicyStatus.PENDING_PAYMENT,
			CustomerPolicyStatus.ACTIVE, CustomerPolicyStatus.PAYMENT_DUE, CustomerPolicyStatus.GRACE_PERIOD);
	private static final List<PaymentStatus> UNPAID_STATUSES = List.of(PaymentStatus.PENDING, PaymentStatus.OVERDUE);

	private final CustomerPolicyRepository customerPolicies;
	private final PaymentRecordRepository payments;
	private final NotificationService notificationService;

	@Scheduled(cron = "0 0 0 * * *")
	@Transactional
	public void runDailyLifecycleCheck() {
		LocalDate today = LocalDate.now();
		for (CustomerPolicy cp : customerPolicies.findByStatusIn(IN_FORCE_STATUSES)) {
			if (!cp.getEndDate().isAfter(today)) {
				expirePolicy(cp);
				continue;
			}
			notifyExpiringSoon(cp, today);
			if (cp.getTotalInstallments() == null || cp.getInstallmentAmount() == null) {
				continue;
			}
			materializeDueInstallments(cp, today);
			evaluatePaymentState(cp, today);
		}
	}

	/** Fires once per policy when its term enters the final {@link #EXPIRING_SOON_WINDOW_DAYS} days. */
	private void notifyExpiringSoon(CustomerPolicy cp, LocalDate today) {
		if (cp.isExpiringSoonNotified()) {
			return;
		}
		long daysToExpiry = cp.getEndDate().toEpochDay() - today.toEpochDay();
		if (daysToExpiry > EXPIRING_SOON_WINDOW_DAYS) {
			return;
		}
		cp.setExpiringSoonNotified(true);
		String policyLabel = cp.getPolicy().getPolicyName() + " (" + cp.getPolicyNumber() + ")";
		notificationService.notifyCustomer(cp.getCustomer().getUserId(), "Policy expiring soon",
				"Your policy " + policyLabel + " will expire on " + cp.getEndDate()
						+ ". Consider renewing it to keep your coverage active.",
				NotificationCategory.POLICY, NotificationPriority.MEDIUM, cp.getPolicyNumber());
		notificationService.notifyAdmin("Policy expiring soon",
				cp.getCustomer().getName() + "'s policy " + policyLabel + " will expire on " + cp.getEndDate() + ".",
				NotificationCategory.POLICY, NotificationPriority.LOW, cp.getPolicyNumber());
	}

	private void expirePolicy(CustomerPolicy cp) {
		cp.setStatus(CustomerPolicyStatus.EXPIRED);
		String policyLabel = cp.getPolicy().getPolicyName() + " (" + cp.getPolicyNumber() + ")";
		notificationService.notifyCustomer(cp.getCustomer().getUserId(), "Policy expired",
				"Your policy " + policyLabel
						+ " has reached the end of its term and has expired. Please renew it if you wish to continue enjoying coverage.",
				NotificationCategory.POLICY, NotificationPriority.HIGH, cp.getPolicyNumber());
		notificationService.notifyAdmin("Policy expired",
				cp.getCustomer().getName() + "'s policy " + policyLabel + " has expired.", NotificationCategory.POLICY,
				NotificationPriority.LOW, cp.getPolicyNumber());
	}

	/** Creates PENDING installment records for every due date that has entered its reminder window. */
	private void materializeDueInstallments(CustomerPolicy cp, LocalDate today) {
		LocalDate cursor = cp.getNextDueDate();
		int unpaidCount = payments
				.findByCustomerPolicy_CustomerPolicyIdAndStatusInOrderByDueDateAsc(cp.getCustomerPolicyId(), UNPAID_STATUSES)
				.size();
		int intervalMonths = cp.getPolicy().getPaymentIntervalMonths();
		while (cursor != null
				&& cp.getPaidInstallments() + unpaidCount < cp.getTotalInstallments()
				&& !cursor.minusDays(REMINDER_WINDOW_DAYS).isAfter(today)) {
			PaymentRecord installment = new PaymentRecord();
			installment.setPaymentNumber("PAY-" + System.nanoTime());
			installment.setCustomerPolicy(cp);
			installment.setAmount(cp.getInstallmentAmount());
			installment.setDueDate(cursor);
			installment.setStatus(PaymentStatus.PENDING);
			payments.save(installment);
			unpaidCount++;
			cursor = cursor.plusMonths(intervalMonths);
		}
		cp.setNextDueDate(cp.getPaidInstallments() + unpaidCount >= cp.getTotalInstallments() ? null : cursor);
	}

	/**
	 * Walks every unpaid installment in due-date order. Each one whose grace period has already
	 * been exhausted is counted as missed and we move on to the next - this is what lets the
	 * engine correctly keep counting past the first missed installment (e.g. after a long period
	 * of neglect several installments can be simultaneously overdue) instead of getting stuck
	 * re-evaluating only the oldest one forever.
	 */
	private void evaluatePaymentState(CustomerPolicy cp, LocalDate today) {
		List<PaymentRecord> unpaid = payments.findByCustomerPolicy_CustomerPolicyIdAndStatusInOrderByDueDateAsc(
				cp.getCustomerPolicyId(), UNPAID_STATUSES);
		if (unpaid.isEmpty()) {
			cp.setStatus(CustomerPolicyStatus.ACTIVE);
			return;
		}
		String customerName = cp.getCustomer().getName();
		String policyLabel = cp.getPolicy().getPolicyName() + " (" + cp.getPolicyNumber() + ")";

		for (PaymentRecord due : unpaid) {
			long daysLate = today.toEpochDay() - due.getDueDate().toEpochDay();

			if (daysLate < 0) {
				cp.setStatus(CustomerPolicyStatus.PAYMENT_DUE);
				if (daysLate == -REMINDER_WINDOW_DAYS) {
					notificationService.notifyCustomer(cp.getCustomer().getUserId(), "Premium payment due",
							"Your premium payment of " + due.getAmount() + " for " + policyLabel + " is due on "
									+ due.getDueDate() + ". Please complete the payment before the due date.",
							NotificationCategory.PAYMENT, NotificationPriority.LOW, due.getPaymentNumber());
				}
				return;
			}

			if (due.getStatus() == PaymentStatus.PENDING) {
				due.setStatus(PaymentStatus.OVERDUE);
			}

			if (daysLate == 0) {
				cp.setStatus(CustomerPolicyStatus.PAYMENT_DUE);
				return;
			}
			if (daysLate == 1) {
				cp.setStatus(CustomerPolicyStatus.PENDING_PAYMENT);
				notificationService.notifyCustomer(cp.getCustomer().getUserId(), "Premium payment pending",
						"Your premium payment for " + policyLabel
								+ " is pending. Please complete your payment before the grace period ends to avoid policy lapse.",
						NotificationCategory.PAYMENT, NotificationPriority.HIGH, due.getPaymentNumber());
				return;
			}
			if (daysLate <= GRACE_PERIOD_DAYS) {
				cp.setStatus(CustomerPolicyStatus.GRACE_PERIOD);
				if (daysLate == 2) {
					notificationService.notifyCustomer(cp.getCustomer().getUserId(), "Grace period started",
							"Your policy " + policyLabel + " is currently in its " + GRACE_PERIOD_DAYS
									+ "-day grace period. You can still make payment to keep your policy active.",
							NotificationCategory.PAYMENT, NotificationPriority.HIGH, due.getPaymentNumber());
				}
				return;
			}

			// Grace period exhausted for this installment - it counts as a fully missed interval;
			// move on to see whether the next installment is also due for evaluation.
			if (!due.isCountedAsMissed()) {
				due.setCountedAsMissed(true);
				int missed = (cp.getMissedInstallments() == null ? 0 : cp.getMissedInstallments()) + 1;
				cp.setMissedInstallments(missed);
				if (missed >= CONSECUTIVE_MISS_LIMIT) {
					cp.setStatus(CustomerPolicyStatus.LAPSED);
					notificationService.notifyCustomer(cp.getCustomer().getUserId(), "Policy lapsed",
							"Your policy " + policyLabel + " has been automatically lapsed because you failed to pay "
									+ CONSECUTIVE_MISS_LIMIT + " consecutive premium installments.",
							NotificationCategory.POLICY, NotificationPriority.HIGH, cp.getPolicyNumber());
					notificationService.notifyAdmin("Policy lapsed",
							customerName + "'s policy " + policyLabel + " has lapsed due to " + CONSECUTIVE_MISS_LIMIT
									+ " consecutive missed premium payments.",
							NotificationCategory.POLICY, NotificationPriority.HIGH, cp.getPolicyNumber());
					return;
				}
				notificationService.notifyAdmin("Premium payment overdue",
						customerName + "'s installment for policy " + policyLabel + " was due on " + due.getDueDate()
								+ " and remains unpaid (" + missed + " consecutive missed installment"
								+ (missed > 1 ? "s" : "") + ").",
						NotificationCategory.PAYMENT, NotificationPriority.MEDIUM, due.getPaymentNumber());
			}
		}
		// Every unpaid installment has exceeded its grace period but the miss count is still under
		// the lapse threshold (only possible after materializing several intervals at once).
		cp.setStatus(CustomerPolicyStatus.GRACE_PERIOD);
	}
}
