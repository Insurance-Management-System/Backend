package com.insurance.auth.services;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import com.insurance.auth.client.InsuranceServiceClient;
import com.insurance.auth.client.InsuranceServiceClient.CustomerSyncRequest;
import com.insurance.auth.entities.RefreshToken;

import com.insurance.auth.dtos.request.LoginRequest;
import com.insurance.auth.dtos.request.LogoutRequest;
import com.insurance.auth.dtos.request.RefreshTokenRequest;
import com.insurance.auth.dtos.request.RegisterRequest;
import com.insurance.auth.dtos.response.ApiResponse;
import com.insurance.auth.dtos.response.AuthResponse;
import com.insurance.auth.dtos.response.UserResponse;
import com.insurance.auth.entities.Role;
import com.insurance.auth.entities.User;
import com.insurance.auth.entities.UserStatus;
import com.insurance.auth.exception.DuplicateResourceException;
import com.insurance.auth.exception.InvalidRequestException;
import com.insurance.auth.exception.ResourceNotFoundException;
import com.insurance.auth.repositories.RefreshTokenRepository;
import com.insurance.auth.repositories.RoleRepository;
import com.insurance.auth.repositories.UserRepository;
import com.insurance.auth.security.CustomUserDetails;
import com.insurance.auth.security.JwtUtil;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtUtil jwtUtil;

    private final RefreshTokenRepository refreshTokenRepository;
    private final InsuranceServiceClient insuranceServiceClient;
    private final String internalToken;

    public AuthService(UserRepository userRepository,
            RoleRepository roleRepository,
            PasswordEncoder passwordEncoder,
            AuthenticationManager authenticationManager,
            JwtUtil jwtUtil,
            RefreshTokenRepository refreshTokenRepository,
            InsuranceServiceClient insuranceServiceClient,
            @org.springframework.beans.factory.annotation.Value("${app.internal.service-token}") String internalToken) {

                    this.userRepository = userRepository;
                    this.roleRepository = roleRepository;
                    this.passwordEncoder = passwordEncoder;
                    this.authenticationManager = authenticationManager;
                    this.jwtUtil = jwtUtil;
                    this.refreshTokenRepository = refreshTokenRepository;
                    this.insuranceServiceClient = insuranceServiceClient;
                    this.internalToken = internalToken;
                    }

    @Transactional
    public ApiResponse register(RegisterRequest request) {
    	 // 1. Email already exists
        if (userRepository.existsByEmail(request.getEmail())) {
        	throw new DuplicateResourceException("Email already exists.");
        }

        // 2. Password confirmation
        if (!request.getPassword().equals(request.getConfirmPassword())) {
        	throw new InvalidRequestException("Passwords do not match.");
        }

        // 3. Fetch CUSTOMER role
        Role role = roleRepository.findByRoleName("CUSTOMER")
                .orElseThrow(() ->
                 new ResourceNotFoundException("Customer role not found."));

        // 4. Create User
        User user = new User();

        user.setFirstName(request.getFirstName());
        user.setLastName(request.getLastName());
        user.setEmail(request.getEmail());
        user.setPhone(request.getPhone());

        user.setPassword(passwordEncoder.encode(request.getPassword()));

        user.setRole(role);

        user.setStatus(UserStatus.ACTIVE);

        user.setEmailVerified(false);

        // 5. Save
        User savedUser = userRepository.save(user);
        syncCustomer(savedUser);


        // 8. Build Response
        return new ApiResponse(
                true,
                "Registration successful. Please login.",
                LocalDateTime.now()
        );
    }

    private void syncCustomer(User user) {
        CustomerSyncRequest body = new CustomerSyncRequest(
                user.getId(),
                user.getFirstName(),
                user.getLastName(),
                user.getEmail(),
                user.getPhone());
        insuranceServiceClient.createCustomer(internalToken, body);
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {

        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        request.getEmail(),
                        request.getPassword()));

        User user = userRepository.findByEmail(request.getEmail())
                .orElseThrow(() ->
                        new UsernameNotFoundException("User not found."));

        CustomUserDetails userDetails = new CustomUserDetails(user);

        // Access Token contains userId + role
        String accessToken = jwtUtil.generateAccessToken(user);

        // Refresh Token contains only username
        String refreshToken = jwtUtil.generateRefreshToken(userDetails);

        RefreshToken refreshTokenEntity = new RefreshToken();

        refreshTokenEntity.setToken(refreshToken);
        refreshTokenEntity.setUser(user);
        refreshTokenEntity.setExpiryDate(
                LocalDateTime.now().plusDays(7));

        refreshTokenRepository.deleteByUser(user);

        refreshTokenRepository.save(refreshTokenEntity);

        return AuthResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .tokenType("Bearer")
                .expiresIn(jwtUtil.getJwtExpirationInSeconds())
                .user(toUserResponse(user))
                .build();
    }

    @Transactional
    public AuthResponse refreshToken(RefreshTokenRequest request) {

        String token = request.getRefreshToken();

        RefreshToken refreshToken = refreshTokenRepository
                .findByToken(token)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Invalid refresh token."));

        if (refreshToken.isRevoked()) {
            throw new InvalidRequestException("Refresh token has been revoked.");
        }

        if (refreshToken.getExpiryDate().isBefore(LocalDateTime.now())) {
            throw new InvalidRequestException("Refresh token has expired.");
        }

        User user = refreshToken.getUser();

        // New Access Token
        String accessToken = jwtUtil.generateAccessToken(user);

        return AuthResponse.builder()
                .accessToken(accessToken)
                .refreshToken(token)
                .user(toUserResponse(user))
                .tokenType("Bearer")
                .expiresIn(jwtUtil.getJwtExpirationInSeconds())
                .build();
    }

    @Transactional
    public ApiResponse logout(LogoutRequest request) {

        RefreshToken refreshToken = refreshTokenRepository
                .findByToken(request.getRefreshToken())
                .orElseThrow(() -> new ResourceNotFoundException("Invalid refresh token."));

        refreshTokenRepository.delete(refreshToken);

        return new ApiResponse(true, "Logged out successfully.",LocalDateTime.now());
    }

    private UserResponse toUserResponse(User user) {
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
}
