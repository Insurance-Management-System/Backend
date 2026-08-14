package com.insurance.controller;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.insurance.dtos.PaymentDto;
import com.insurance.security.CurrentUserAccessor;
import com.insurance.service.PaymentRecordService;

import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentController {

	private final PaymentRecordService paymentRecordService;
	private final CurrentUserAccessor currentUserAccessor;

	@PatchMapping("/{id}/pay")
	@Transactional
	public PaymentDto pay(Authentication authentication, @PathVariable String id) {
		currentUserAccessor.requireSameCustomerOrAdmin(authentication, paymentRecordService.resolveOwnerUserId(id));
		return paymentRecordService.pay(id);
	}

	@PatchMapping("/{id}/fail")
	@Transactional
	public PaymentDto fail(Authentication authentication, @PathVariable String id) {
		currentUserAccessor.requireSameCustomerOrAdmin(authentication, paymentRecordService.resolveOwnerUserId(id));
		return paymentRecordService.fail(id);
	}
}
