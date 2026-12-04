package com.securepay.auth.web.dto;

import java.util.Set;

public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresInSeconds,
                            boolean mustChangePassword, Long userId, String username, Set<String> roles) {
}
