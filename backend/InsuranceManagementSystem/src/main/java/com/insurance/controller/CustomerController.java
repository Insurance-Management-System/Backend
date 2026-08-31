package com.insurance.controller;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.insurance.custom_exception.InvalidRequestException;
import com.insurance.dtos.CustomerDto;
import com.insurance.dtos.CustomerKycRequest;
import com.insurance.dtos.CustomerUpdateRequest;
import com.insurance.security.CurrentUserAccessor;
import com.insurance.security.JwtAuthenticationFilter.AuthenticatedUser;
import com.insurance.service.CustomerService;
import com.insurance.util.IdFormat;

import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class CustomerController {

	private final CustomerService customerService;
	private final CurrentUserAccessor currentUserAccessor;

	@PutMapping("/customers/{id}")
	@Transactional
	public CustomerDto updateCustomer(Authentication authentication, @PathVariable String id,
			@RequestBody CustomerUpdateRequest request) {
		Long userId = IdFormat.parseNumericId(id);
		currentUserAccessor.requireSameCustomerOrAdmin(authentication, userId);
		return customerService.updateCustomer(userId, request);
	}

	@PostMapping("/kyc")
	@Transactional
	public CustomerDto completeKyc(Authentication authentication, @Valid @RequestBody CustomerKycRequest request) {
		AuthenticatedUser user = currentUserAccessor.currentUser(authentication);
		if (currentUserAccessor.isAdmin(user)) {
			throw new InvalidRequestException("KYC can only be submitted for a customer account.");
		}
		return customerService.completeKyc(user.userId(), request);
	}
}
