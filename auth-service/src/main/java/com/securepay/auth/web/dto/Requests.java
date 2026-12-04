package com.securepay.auth.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Set;

public final class Requests {
    private Requests() {
    }

    public record Login(@NotBlank String username, @NotBlank String password) {
    }

    public record Refresh(@NotBlank String refreshToken) {
    }

    public record Register(@NotBlank @Size(min = 3, max = 60) @Pattern(regexp = "[A-Za-z0-9._-]+") String username,
                           @NotBlank @Email @Size(max = 160) String email,
                           @NotBlank @Size(max = 72) String password) {
    }

    public record ChangePassword(@NotBlank String currentPassword, @NotBlank @Size(max = 72) String newPassword) {
    }

    public record CreateUser(@NotBlank @Size(min = 3, max = 60) @Pattern(regexp = "[A-Za-z0-9._-]+") String username,
                             @NotBlank @Email @Size(max = 160) String email,
                             @NotBlank @Size(max = 72) String temporaryPassword,
                             Set<String> roles) {
    }

    public record SetRoles(Set<String> roles) {
    }

    public record ResetPassword(@NotBlank @Size(max = 72) String temporaryPassword) {
    }
}
