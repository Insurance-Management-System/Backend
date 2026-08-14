package com.insurance.auth.dtos.response;


import java.time.LocalDateTime;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class ApiResponse {

    private boolean success;

    private String message;

    private LocalDateTime timestamp = LocalDateTime.now();

}
