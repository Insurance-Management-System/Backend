package com.insurance.auth.controller;


import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import com.insurance.auth.client.InsuranceServiceClient;
import com.insurance.auth.dtos.request.ChangePasswordRequest;
import com.insurance.auth.dtos.request.ForgotPasswordRequest;
import com.insurance.auth.dtos.request.LoginRequest;
import com.insurance.auth.dtos.request.LogoutRequest;
import com.insurance.auth.dtos.request.RefreshTokenRequest;
import com.insurance.auth.dtos.request.RegisterRequest;
import com.insurance.auth.dtos.request.ResetPasswordRequest;
import com.insurance.auth.dtos.response.ApiResponse;
import com.insurance.auth.dtos.response.AuthResponse;
import com.insurance.auth.dtos.response.UserResponse;
import com.insurance.auth.entities.PasswordResetToken;
import com.insurance.auth.entities.User;
import com.insurance.auth.exception.DuplicateResourceException;
import com.insurance.auth.exception.InvalidRequestException;
import com.insurance.auth.exception.ResourceNotFoundException;
import com.insurance.auth.repositories.PasswordResetTokenRepository;
import com.insurance.auth.repositories.RoleRepository;
import com.insurance.auth.repositories.UserRepository;
import com.insurance.auth.services.AuthService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/auth")
@Validated
public class AuthController {

    private final AuthService authService;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final InsuranceServiceClient insuranceServiceClient;

    @Value("${app.internal.service-token}")
    private String internalToken;

    public AuthController(AuthService authService, UserRepository userRepository, RoleRepository roleRepository,
            PasswordResetTokenRepository passwordResetTokenRepository, PasswordEncoder passwordEncoder,
            InsuranceServiceClient insuranceServiceClient) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.insuranceServiceClient = insuranceServiceClient;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse> register(
            @Valid @RequestBody RegisterRequest request) {

        return new ResponseEntity<>(
                authService.register(request),
                HttpStatus.CREATED);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @Valid @RequestBody LoginRequest request) {

        return ResponseEntity.ok(
                authService.login(request));
    }
    
    @PostMapping("/refresh-token")
    public ResponseEntity<AuthResponse> refreshToken(
            @Valid @RequestBody RefreshTokenRequest request) {

        return ResponseEntity.ok(authService.refreshToken(request));
    }
    
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse> logout(
            @Valid @RequestBody LogoutRequest request) {

        return ResponseEntity.ok(authService.logout(request));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<ApiResponse> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        User user = userRepository.findByEmail(request.getEmail())
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        String token = UUID.randomUUID().toString();
        passwordResetTokenRepository.save(new PasswordResetToken(token, java.time.LocalDateTime.now().plusMinutes(15), user));
        return ResponseEntity.ok(new ApiResponse(true, "Password reset OTP/token generated: " + token,
                java.time.LocalDateTime.now()));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new InvalidRequestException("Passwords do not match.");
        }
        PasswordResetToken token = passwordResetTokenRepository.findByToken(request.getToken())
                .orElseThrow(() -> new ResourceNotFoundException("Invalid reset token."));
        if (token.isUsed() || token.getExpiryDate().isBefore(java.time.LocalDateTime.now())) {
            throw new InvalidRequestException("Reset token is expired or used.");
        }
        User user = token.getUser();
        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        token.setUsed(true);
        userRepository.save(user);
        passwordResetTokenRepository.save(token);
        return ResponseEntity.ok(new ApiResponse(true, "Password reset successfully.", java.time.LocalDateTime.now()));
    }

    @PostMapping("/change-password")
    public ResponseEntity<ApiResponse> changePassword(Authentication authentication,
            @Valid @RequestBody ChangePasswordRequest request) {
        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new InvalidRequestException("Passwords do not match.");
        }
        User user = userRepository.findByEmail(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        if (!passwordEncoder.matches(request.getOldPassword(), user.getPassword())) {
            throw new InvalidRequestException("Old password is incorrect.");
        }
        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);
        return ResponseEntity.ok(new ApiResponse(true, "Password changed successfully.", java.time.LocalDateTime.now()));
    }

    @PostMapping("/verify-email")
    public ResponseEntity<ApiResponse> verifyEmail(@RequestParam String email) {
        User user = userRepository.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("User not found."));
        user.setEmailVerified(true);
        userRepository.save(user);
        return ResponseEntity.ok(new ApiResponse(true, "Email verified successfully.", java.time.LocalDateTime.now()));
    }

    @GetMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<UserResponse>> users() {
        return ResponseEntity.ok(userRepository.findAll().stream().map(this::toResponse).toList());
    }

    @DeleteMapping("/users/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse> deleteUser(@PathVariable Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        if ("ADMIN".equals(user.getRole().getRoleName())) {
            throw new InvalidRequestException("Admin users cannot be deleted from this screen.");
        }
        insuranceServiceClient.deleteCustomer(internalToken, id);
        userRepository.delete(user);
        return ResponseEntity.ok(new ApiResponse(true, "User deleted successfully.", java.time.LocalDateTime.now()));
    }

    @PutMapping("/users/{id}")
    public ResponseEntity<UserResponse> updateUser(Authentication authentication, @PathVariable Long id,
            @RequestBody UserUpdateRequest request) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));
        boolean admin = authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
        if (!admin && !authentication.getName().equalsIgnoreCase(user.getEmail())) {
            throw new InvalidRequestException("You are not allowed to update this user.");
        }
        if (request.email() != null && !request.email().isBlank()
                && userRepository.existsByEmailAndIdNot(request.email(), id)) {
            throw new DuplicateResourceException("Email already exists.");
        }
        if (request.name() != null && !request.name().isBlank()) {
            String[] parts = request.name().trim().split("\\s+", 2);
            user.setFirstName(parts[0]);
            user.setLastName(parts.length > 1 ? parts[1] : "");
        }
        if (request.email() != null && !request.email().isBlank()) {
            user.setEmail(request.email());
        }
        if (request.phone() != null) {
            user.setPhone(request.phone());
        }
        User saved = userRepository.save(user);
        insuranceServiceClient.createCustomer(internalToken, new InsuranceServiceClient.CustomerSyncRequest(
                saved.getId(), saved.getFirstName(), saved.getLastName(), saved.getEmail(), saved.getPhone()));
        return ResponseEntity.ok(toResponse(saved));
    }

    @GetMapping("/roles")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<String>> roles() {
        return ResponseEntity.ok(roleRepository.findAll().stream().map(role -> role.getRoleName()).toList());
    }

    private UserResponse toResponse(User user) {
        UserResponse response = new UserResponse();
        response.setId(user.getId());
        response.setFirstName(user.getFirstName());
        response.setLastName(user.getLastName());
        response.setEmail(user.getEmail());
        response.setPhone(user.getPhone());
        response.setRole(user.getRole().getRoleName());
        response.setStatus(user.getStatus());
        response.setEmailVerified(user.isEmailVerified());
        return response;
    }

    public record UserUpdateRequest(String name, String email, String phone) {
    }
}
