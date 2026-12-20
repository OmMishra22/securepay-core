package com.securepay.auth.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.repository.AuthUserRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class InternalContactControllerTest {
    private final AuthUserRepository users = mock(AuthUserRepository.class);
    private final InternalContactController controller = new InternalContactController(users, "s3cret");

    @Test
    void needsTheInternalSecret() {
        assertEquals(401, controller.contact(5L, null).getStatusCode().value());
        assertEquals(401, controller.contact(5L, "wrong").getStatusCode().value());
    }

    @Test
    void withoutAConfiguredSecretEverythingIsRefused() {
        assertEquals(401, new InternalContactController(users, "").contact(5L, "").getStatusCode().value());
    }

    @Test
    void anUnverifiedAddressIsNeverReturned() {
        AuthUser u = new AuthUser("asha", "asha@example.test", "h", false);
        when(users.findByCustomerId(5L)).thenReturn(Optional.of(u));
        var unverified = controller.contact(5L, "s3cret").getBody();
        assertNull(unverified.email());
        u.markEmailVerified(Instant.now());
        assertEquals("asha@example.test", controller.contact(5L, "s3cret").getBody().email());
        assertEquals(404, controller.contact(6L, "s3cret").getStatusCode().value());
    }
}
