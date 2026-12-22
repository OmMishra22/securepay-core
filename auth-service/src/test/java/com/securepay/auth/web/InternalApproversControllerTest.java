package com.securepay.auth.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.repository.AuthUserRepository;
import java.util.List;
import org.junit.jupiter.api.Test;

class InternalApproversControllerTest {
    private final AuthUserRepository users = mock(AuthUserRepository.class);
    private final InternalApproversController controller = new InternalApproversController(users, "s3cret");

    private AuthUser user(long id, String email) {
        AuthUser u = mock(AuthUser.class);
        when(u.getId()).thenReturn(id);
        when(u.getEmail()).thenReturn(email);
        return u;
    }

    @Test
    void returnsConfirmedApproversExceptTheRequester() {
        AuthUser first = user(1, "a@example.com");   // build the mocks before stubbing: a mock call inside when(...) breaks Mockito
        AuthUser second = user(2, "b@example.com");
        when(users.findNotifiableWithPermission("FUNDING_APPROVE")).thenReturn(List.of(first, second));
        var r = controller.approvers("FUNDING_APPROVE", 1L, "s3cret");
        assertEquals(200, r.getStatusCode().value());
        assertEquals(List.of("b@example.com"), r.getBody().emails());
    }

    @Test
    void refusesWithoutTheInternalSecretAndWhenNoneIsConfigured() {
        assertEquals(401, controller.approvers("FUNDING_APPROVE", null, "wrong").getStatusCode().value());
        assertEquals(401, controller.approvers("FUNDING_APPROVE", null, null).getStatusCode().value());
        assertEquals(401, new InternalApproversController(users, "").approvers("FUNDING_APPROVE", null, "").getStatusCode().value());
        verifyNoInteractions(users);
    }

    @Test
    void onlyApprovalPermissionsCanBeQueried() {
        assertEquals(400, controller.approvers("USER_READ", null, "s3cret").getStatusCode().value());
        assertEquals(400, controller.approvers("ADMIN", null, "s3cret").getStatusCode().value());
    }
}
