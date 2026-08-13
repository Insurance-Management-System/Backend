package com.insurance.auth.repositories;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.insurance.auth.entities.RefreshToken;
import com.insurance.auth.entities.User;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long>{
	
    Optional<RefreshToken> findByToken(String token);

    void deleteByUser(User user);
}
