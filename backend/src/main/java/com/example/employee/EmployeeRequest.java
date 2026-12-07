package com.example.employee;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EmployeeRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Size(max = 100) String role) {
}
