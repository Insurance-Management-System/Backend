package com.insurance.security;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import com.insurance.custom_exception.InvalidRequestException;
import com.insurance.security.JwtAuthenticationFilter.AuthenticatedUser;

@Component
public class CurrentUserAccessor {

	public AuthenticatedUser currentUser(Authentication authentication) {
		if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
			throw new InvalidRequestException("Authenticated user is required");
		}
		return user;
	}

	public boolean isAdmin(AuthenticatedUser user) {
		return "ADMIN".equalsIgnoreCase(user.role());
	}

	public void requireSameCustomerOrAdmin(Authentication authentication, Long userId) {
		AuthenticatedUser user = currentUser(authentication);
		if (!isAdmin(user) && !user.userId().equals(userId)) {
			throw new InvalidRequestException("You are not allowed to access this customer's data.");
		}
	}
}
