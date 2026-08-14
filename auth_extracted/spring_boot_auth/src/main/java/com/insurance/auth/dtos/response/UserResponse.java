package com.insurance.auth.dtos.response;

import com.insurance.auth.entities.UserStatus;
import lombok.Data;

@Data
public class UserResponse {

    private Long id;

    private String firstName;

    private String lastName;

    private String email;

    private String phone;

    private String role;

    private UserStatus status;

    private boolean emailVerified;

}