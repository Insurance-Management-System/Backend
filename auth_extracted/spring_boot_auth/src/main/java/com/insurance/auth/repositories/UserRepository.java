package com.insurance.auth.repositories;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.insurance.auth.entities.User;

public interface UserRepository extends JpaRepository<User, Long>{

	  Optional<User> findByEmail(String email);

	    boolean existsByEmail(String email);

	    boolean existsByEmailAndIdNot(String email, Long id);
}
