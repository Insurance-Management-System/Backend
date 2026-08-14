package com.insurance.controller;

import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.insurance.dtos.ClaimDraftRequest;
import com.insurance.dtos.ClaimDto;
import com.insurance.dtos.ClaimSubmitRequest;
import com.insurance.security.CurrentUserAccessor;
import com.insurance.service.ClaimService;
import com.insurance.util.IdFormat;

import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/claims")
@RequiredArgsConstructor
public class ClaimController {

	private final ClaimService claimService;
	private final CurrentUserAccessor currentUserAccessor;

	@PostMapping("/draft")
	@Transactional
	public ClaimDto createDraft(Authentication authentication, @Valid @RequestBody ClaimDraftRequest request) {
		currentUserAccessor.requireSameCustomerOrAdmin(authentication, IdFormat.parseNumericId(request.customerId()));
		return claimService.createDraft(request);
	}

	@PatchMapping("/{id}/submit")
	@Transactional
	public ClaimDto submit(Authentication authentication, @PathVariable String id,
			@Valid @RequestBody ClaimSubmitRequest request) {
		currentUserAccessor.requireSameCustomerOrAdmin(authentication, claimService.resolveOwnerUserId(id));
		return claimService.submit(id, request);
	}

	@PatchMapping("/{id}/status")
	@PreAuthorize("hasRole('ADMIN')")
	@Transactional
	public ClaimDto setStatus(@PathVariable String id, @RequestBody Map<String, String> body) {
		return claimService.setStatus(id, body.getOrDefault("status", ""));
	}
}
