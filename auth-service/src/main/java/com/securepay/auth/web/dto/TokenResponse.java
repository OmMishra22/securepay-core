package com.securepay.auth.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Set;

/** The refresh token is delivered as an HttpOnly cookie and is never part of the JSON body sent to browsers. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresInSeconds,
                            boolean mustChangePassword, Long userId, String username, Set<String> roles) {

    public TokenResponse withoutRefreshToken() {
        return new TokenResponse(accessToken, null, tokenType, expiresInSeconds, mustChangePassword, userId, username, roles);
    }
}
