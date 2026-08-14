package com.insurance.auth.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.insurance.auth.entities.Role;
import com.insurance.auth.entities.User;
import com.insurance.auth.entities.UserStatus;
import com.insurance.auth.repositories.RoleRepository;
import com.insurance.auth.repositories.UserRepository;

import lombok.RequiredArgsConstructor;

@Configuration
@RequiredArgsConstructor
public class DataInitializer {

    private final RoleRepository roleRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    
    @Value("${app.admin.firstname}")
    private String adminFirstName;

    @Value("${app.admin.lastname}")
    private String adminLastName;

    @Value("${app.admin.email}")
    private String adminEmail;

    @Value("${app.admin.password}")
    private String adminPassword;

    @Bean
    CommandLineRunner initData() {
        return args -> {

            // 1. Create Roles

            Role adminRole = roleRepository.findByRoleName("ADMIN")
                    .orElseGet(() ->
                            roleRepository.save(
                                    new Role("ADMIN", "System Administrator")));

            Role customerRole = roleRepository.findByRoleName("CUSTOMER")
                    .orElseGet(() ->
                            roleRepository.save(
                            new Role("CUSTOMER", "Insurance Customer")));

            // 2. Create Default Admin

            if (!userRepository.existsByEmail(adminEmail)) {

                User admin = new User();

                admin.setFirstName(adminFirstName);
                admin.setLastName(adminLastName);
                admin.setEmail(adminEmail);
                admin.setPassword(passwordEncoder.encode(adminPassword));
                admin.setRole(adminRole);
                admin.setStatus(UserStatus.ACTIVE);
                admin.setEmailVerified(true);

                userRepository.save(admin);

                System.out.println("Default admin created.");
            }

            if (!userRepository.existsByEmail("vrushabh@gmail.com")) {
                User customer = new User();
                customer.setFirstName("Vrushabh");
                customer.setLastName("T");
                customer.setEmail("vrushabh@gmail.com");
                customer.setPhone("9898912121");
                customer.setPassword(passwordEncoder.encode("demo1234"));
                customer.setRole(customerRole);
                customer.setStatus(UserStatus.ACTIVE);
                customer.setEmailVerified(true);
                userRepository.save(customer);
                System.out.println("Default customer created.");
            }

        };
    }
}
