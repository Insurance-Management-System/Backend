package com.insurance.service;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.insurance.custom_exception.DuplicateResourceException;
import com.insurance.custom_exception.ResourceNotFoundException;
import com.insurance.dtos.CustomerDto;
import com.insurance.dtos.CustomerKycRequest;
import com.insurance.dtos.CustomerUpdateRequest;
import com.insurance.entities.Customer;
import com.insurance.entities.KycStatus;
import com.insurance.entities.NotificationCategory;
import com.insurance.entities.NotificationPriority;
import com.insurance.repository.CustomerRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional
public class CustomerService {

	private final CustomerRepository customers;
	private final NotificationService notificationService;

	@Transactional(readOnly = true)
	public List<CustomerDto> getVisibleCustomers(Long forCustomerUserId) {
		List<Customer> visible = forCustomerUserId == null
				? customers.findAll()
				: customers.findByUserId(forCustomerUserId).stream().toList();
		return visible.stream().map(this::toDto).toList();
	}

	@Transactional(readOnly = true)
	public Customer findEntityByUserId(Long userId) {
		return customers.findByUserId(userId)
				.orElseThrow(() -> new ResourceNotFoundException("Customer not found for userId: " + userId));
	}

	public CustomerDto updateCustomer(Long userId, CustomerUpdateRequest request) {
		Customer customer = findEntityByUserId(userId);
		if (request.name() != null) {
			customer.setName(request.name());
		}
		if (request.email() != null) {
			customer.setEmail(request.email());
		}
		if (request.phone() != null) {
			customer.setPhone(request.phone());
		}
		if (request.address() != null) {
			customer.setAddress(request.address());
		}
		if (request.aadhaar() != null && !request.aadhaar().isBlank()) {
			customer.setAadhaar(request.aadhaar());
		}
		if (request.pan() != null && !request.pan().isBlank()) {
			customer.setPan(request.pan());
		}
		notificationService.notifyCustomer(userId, "Profile updated",
				"Your profile details were updated successfully.", NotificationCategory.PROFILE,
				NotificationPriority.LOW, null);
		return toDto(customer);
	}

	public CustomerDto completeKyc(Long userId, CustomerKycRequest request) {
		Customer customer = findEntityByUserId(userId);
		String aadhaar = request.aadhaar().replaceAll("\\s", "");
		String pan = request.pan().trim().toUpperCase();
		if (customers.existsByAadhaar(aadhaar) && !aadhaar.equals(customer.getAadhaar())) {
			throw new DuplicateResourceException("Aadhaar number is already registered.");
		}
		if (customers.existsByPan(pan) && !pan.equals(customer.getPan())) {
			throw new DuplicateResourceException("PAN number is already registered.");
		}
		customer.setDob(request.dob());
		customer.setGender(request.gender());
		customer.setAddress(request.address().trim());
		customer.setCity(request.city().trim());
		customer.setState(request.state().trim());
		customer.setPincode(request.pincode().trim());
		customer.setAadhaar(aadhaar);
		customer.setPan(pan);
		customer.setOccupation(request.occupation().trim());
		customer.setAnnualIncome(request.annualIncome());
		if (customer.getKycStatus() != KycStatus.VERIFIED) {
			customer.setKycStatus(KycStatus.PENDING_VERIFICATION);
			notificationService.notifyCustomer(userId, "KYC submitted",
					"Your KYC documents have been submitted successfully and are awaiting verification.",
					NotificationCategory.KYC, NotificationPriority.MEDIUM, null);
			notificationService.notifyAdmin("Customer submitted KYC documents",
					customer.getName() + " submitted KYC details and is awaiting verification.",
					NotificationCategory.KYC, NotificationPriority.MEDIUM, String.valueOf(userId));
		}
		return toDto(customers.save(customer));
	}

	public void updateKycStatus(Long userId, KycStatus status) {
		Customer customer = findEntityByUserId(userId);
		customer.setKycStatus(status);
	}

	public CustomerDto toDto(Customer c) {
		return new CustomerDto(String.valueOf(c.getUserId()), c.getName(), c.getEmail(), c.getPhone(), c.getAadhaar(),
				formatAddress(c), c.getCreatedAt().toLocalDate().toString(), c.getKycStatus() == KycStatus.VERIFIED,
				c.getKycStatus().name());
	}

	private String formatAddress(Customer c) {
		return Stream.of(c.getAddress(), c.getCity(), c.getState())
				.filter(part -> part != null && !part.isBlank())
				.collect(Collectors.joining(", "));
	}
}
