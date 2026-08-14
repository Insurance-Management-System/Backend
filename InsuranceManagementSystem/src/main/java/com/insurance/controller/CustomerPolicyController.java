package com.insurance.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.insurance.dtos.BuyPolicyRequest;
import com.insurance.dtos.PurchasedPolicyDto;
import com.insurance.security.CurrentUserAccessor;
import com.insurance.security.JwtAuthenticationFilter.AuthenticatedUser;
import com.insurance.service.CustomerPolicyService;
import com.insurance.util.IdFormat;

import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/purchases")
@RequiredArgsConstructor
public class CustomerPolicyController {

	private final CustomerPolicyService customerPolicyService;
	private final CurrentUserAccessor currentUserAccessor;

	@PostMapping
	@Transactional
	public PurchasedPolicyDto buyPolicy(Authentication authentication, @Valid @RequestBody BuyPolicyRequest request) {
		currentUserAccessor.requireSameCustomerOrAdmin(authentication, IdFormat.parseNumericId(request.customerId()));
		return customerPolicyService.buyPolicy(request);
	}

	@PatchMapping("/{id}/request-cancellation")
	@Transactional
	public PurchasedPolicyDto requestCancellation(Authentication authentication, @PathVariable String id) {
		AuthenticatedUser user = currentUserAccessor.currentUser(authentication);
		return customerPolicyService.requestCancellation(id, user.userId(), currentUserAccessor.isAdmin(user));
	}

	@PatchMapping("/{id}/cancel")
	@PreAuthorize("hasRole('ADMIN')")
	@Transactional
	public PurchasedPolicyDto confirmCancellation(@PathVariable String id) {
		return customerPolicyService.confirmCancellation(id);
	}
}
