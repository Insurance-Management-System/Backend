package com.insurance.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.insurance.dtos.PolicyDto;
import com.insurance.dtos.PolicyWriteRequest;
import com.insurance.security.CurrentUserAccessor;
import com.insurance.security.JwtAuthenticationFilter.AuthenticatedUser;
import com.insurance.service.PolicyService;

import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/policies")
@RequiredArgsConstructor
public class PolicyController {

	private final PolicyService policyService;
	private final CurrentUserAccessor currentUserAccessor;

	@GetMapping
	public List<PolicyDto> getAllPolicies(Authentication authentication) {
		AuthenticatedUser user = currentUserAccessor.currentUser(authentication);
		Long forCustomerUserId = currentUserAccessor.isAdmin(user) ? null : user.userId();
		return policyService.getAllPolicies(forCustomerUserId);
	}

	@PostMapping
	@PreAuthorize("hasRole('ADMIN')")
	@Transactional
	public PolicyDto savePolicy(@Valid @RequestBody PolicyWriteRequest request) {
		return policyService.savePolicy(request);
	}

	@DeleteMapping("/{id}")
	@PreAuthorize("hasRole('ADMIN')")
	@Transactional
	public ResponseEntity<Void> deletePolicy(@PathVariable String id) {
		policyService.deletePolicy(id);
		return ResponseEntity.noContent().build();
	}

	@PatchMapping("/{id}/active")
	@PreAuthorize("hasRole('ADMIN')")
	@Transactional
	public PolicyDto setActive(@PathVariable String id, @RequestBody Map<String, Boolean> body) {
		return policyService.setActive(id, Boolean.TRUE.equals(body.get("active")));
	}
}
