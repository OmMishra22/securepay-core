package com.securepay.auth.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.UserStatus;
import com.securepay.auth.repository.AuthUserRepository;
import com.securepay.auth.service.AuthService;
import com.securepay.auth.service.EmailVerificationService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class SessionCheckTest {
    private final AuthUserRepository users = mock(AuthUserRepository.class);
    private final AuthController controller = new AuthController(mock(AuthService.class), null, null, mock(EmailVerificationService.class), users, null, null);

    private static Jwt token(long userId) {
        return Jwt.withTokenValue("t").header("alg", "none").subject(String.valueOf(userId)).build();
    }

    @Test
    void anActiveAccountPasses() {
        when(users.findById(7L)).thenReturn(Optional.of(new AuthUser("asha", "a@x.test", "h", false)));
        assertEquals(204, controller.sessionCheck(token(7)).getStatusCode().value());
    }

    @Test
    void aDeactivatedOrMissingAccountIsRefusedEvenWithAValidToken() {
        AuthUser disabled = new AuthUser("asha", "a@x.test", "h", false);
        disabled.setStatus(UserStatus.DISABLED);
        when(users.findById(7L)).thenReturn(Optional.of(disabled));
        assertEquals(401, controller.sessionCheck(token(7)).getStatusCode().value());
        assertEquals(401, controller.sessionCheck(token(8)).getStatusCode().value());
    }
}
