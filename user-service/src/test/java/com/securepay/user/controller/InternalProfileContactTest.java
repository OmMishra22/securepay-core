package com.securepay.user.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.securepay.user.model.User;
import com.securepay.user.repository.UserRepository;
import com.securepay.user.service.BalanceService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;

class InternalProfileContactTest {
    private final UserRepository users = mock(UserRepository.class);
    private final InternalProfileController controller = new InternalProfileController(
            users, mock(BalanceService.class), new MockEnvironment().withProperty("INTERNAL_SECRET", "s3cret"));

    @Test
    void contactNeedsTheInternalSecret() {
        assertEquals(HttpStatus.UNAUTHORIZED, controller.contact(5L, null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, controller.contact(5L, "wrong").getStatusCode());
    }

    @Test
    void returnsNameAndEmailOrNotFound() {
        when(users.findById(5L)).thenReturn(Optional.of(new User("Asha", "asha@example.test", "9")));
        var ok = controller.contact(5L, "s3cret");
        assertEquals(HttpStatus.OK, ok.getStatusCode());
        assertNotNull(ok.getBody());
        assertEquals("asha@example.test", ok.getBody().email());
        assertEquals(HttpStatus.NOT_FOUND, controller.contact(6L, "s3cret").getStatusCode());
    }
}
