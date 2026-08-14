package com.insurance.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.insurance.custom_exception.InvalidRequestException;
import com.insurance.entities.Customer;
import com.insurance.entities.KycStatus;
import com.insurance.entities.NotificationCategory;
import com.insurance.entities.NotificationPriority;
import com.insurance.repository.CustomerRepository;
import com.insurance.repository.PaymentRecordRepository;
import com.insurance.service.NotificationService;

import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/internal")
public class InternalCustomerController {
	private final CustomerRepository customers;
	private final PaymentRecordRepository payments;
	private final NotificationService notificationService;

	@Value("${app.internal.service-token}")
	private String internalToken;

	public InternalCustomerController(CustomerRepository customers, PaymentRecordRepository payments,
			NotificationService notificationService) {
		this.customers = customers;
		this.payments = payments;
		this.notificationService = notificationService;
	}

	@PostMapping("/customers")
	@Transactional
	public CustomerSyncResponse createCustomer(@RequestHeader("X-Service-Token") String token,
			@Valid @RequestBody CustomerSyncRequest request) {
		verifyServiceToken(token);
		Customer customer = customers.findByUserId(request.userId()).orElseGet(Customer::new);
		boolean isNewCustomer = customer.getCustomerId() == null;
		customer.setUserId(request.userId());
		customer.setName((request.firstName() + " " + request.lastName()).trim());
		customer.setEmail(request.email());
		customer.setPhone(request.phone());
		if (isNewCustomer) {
			customer.setKycStatus(KycStatus.NOT_STARTED);
		}
		Customer saved = customers.save(customer);
		if (isNewCustomer) {
			notificationService.notifyCustomer(saved.getUserId(), "Registration successful",
					"Welcome to AegisInsure! Your account has been created successfully.", NotificationCategory.SECURITY,
					NotificationPriority.LOW, null);
			notificationService.notifyCustomer(saved.getUserId(), "Complete your KYC",
					"Complete your KYC verification before purchasing an insurance policy.", NotificationCategory.KYC,
					NotificationPriority.MEDIUM, null);
			notificationService.notifyAdmin("New customer registered",
					saved.getName() + " (" + saved.getEmail() + ") has registered a new account.",
					NotificationCategory.SECURITY, NotificationPriority.LOW, String.valueOf(saved.getUserId()));
		}
		return new CustomerSyncResponse(saved.getCustomerId(), saved.getUserId(), saved.getName(), saved.getEmail());
	}

	@DeleteMapping("/customers/{userId}")
	@Transactional
	public ResponseEntity<Void> deleteCustomer(@RequestHeader("X-Service-Token") String token,
			@PathVariable Long userId) {
		verifyServiceToken(token);
		payments.deleteByCustomerPolicy_Customer_UserId(userId);
		customers.deleteByUserId(userId);
		return ResponseEntity.noContent().build();
	}

	private void verifyServiceToken(String token) {
		if (!internalToken.equals(token)) {
			throw new InvalidRequestException("Invalid service token");
		}
	}

	public record CustomerSyncRequest(@NotNull Long userId, @NotBlank String firstName, @NotBlank String lastName,
			@NotBlank String email, @NotBlank String phone) {
	}

	public record CustomerSyncResponse(Long customerId, Long userId, String name, String email) {
	}
}
