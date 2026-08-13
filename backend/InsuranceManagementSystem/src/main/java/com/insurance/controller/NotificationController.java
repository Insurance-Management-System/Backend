package com.insurance.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.insurance.dtos.NotificationDto;
import com.insurance.dtos.NotificationWriteRequest;
import com.insurance.security.CurrentUserAccessor;
import com.insurance.security.JwtAuthenticationFilter.AuthenticatedUser;
import com.insurance.service.NotificationService;

import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

	private final NotificationService notificationService;
	private final CurrentUserAccessor currentUserAccessor;

	@PostMapping
	@PreAuthorize("hasRole('ADMIN')")
	@Transactional
	public NotificationDto create(@Valid @RequestBody NotificationWriteRequest request) {
		return notificationService.create(request);
	}

	@PatchMapping("/{id}/read")
	@Transactional
	public NotificationDto markRead(Authentication authentication, @PathVariable String id) {
		AuthenticatedUser user = currentUserAccessor.currentUser(authentication);
		return notificationService.markRead(id, user.userId(), currentUserAccessor.isAdmin(user));
	}

	@PatchMapping("/read-all")
	@Transactional
	public void markAllRead(Authentication authentication) {
		AuthenticatedUser user = currentUserAccessor.currentUser(authentication);
		notificationService.markAllRead(user.userId(), currentUserAccessor.isAdmin(user));
	}
}
