package com.insurance.auth.security;

import java.util.Collection;
import java.util.List;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import com.insurance.auth.entities.User;

public class CustomUserDetails implements UserDetails {

    private final User user;

    public CustomUserDetails(User user) {
        this.user = user;
    }

    /**
     * Return the original User entity.
     */
    public User getUser() {
        return user;
    }

    /**
     * User's role.
     */
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {

        return List.of(
                new SimpleGrantedAuthority("ROLE_" + user.getRole().getRoleName()));
    }

    /**
     * Password used during authentication.
     */
    @Override
    public String getPassword() {
        return user.getPassword();
    }

    /**
     * Username for authentication.
     * We are using email as the username.
     */
    @Override
    public String getUsername() {
        return user.getEmail();
    }

    /**
     * Account expiration.
     */
    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    /**
     * Account lock status.
     */
    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    /**
     * Credential expiration.
     */
    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    /**
     * Whether the account is enabled.
     */
    @Override
    public boolean isEnabled() {
        return user.getStatus().name().equals("ACTIVE");
    }

}