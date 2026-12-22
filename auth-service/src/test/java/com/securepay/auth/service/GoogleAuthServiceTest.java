package com.securepay.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.Role;
import com.securepay.auth.domain.UserStatus;
import com.securepay.auth.repository.AuthUserRepository;
import com.securepay.auth.repository.RoleRepository;
import com.securepay.auth.web.dto.TokenResponse;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

class GoogleAuthServiceTest {
    private GoogleIdentityVerifier verifier;
    private AuthUserRepository users;
    private RoleRepository roles;
    private UserProfileClient profiles;
    private AuthService auth;
    private GoogleAuthService service;
    private final TokenResponse issued = mock(TokenResponse.class);

    @BeforeEach
    void setUp() {
        verifier = mock(GoogleIdentityVerifier.class);
        users = mock(AuthUserRepository.class);
        roles = mock(RoleRepository.class);
        profiles = mock(UserProfileClient.class);
        auth = mock(AuthService.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode(anyString())).thenReturn("hash");
        Role customer = mock(Role.class);
        when(roles.findByName("CUSTOMER")).thenReturn(Optional.of(customer));
        when(verifier.verify("tok")).thenReturn(new GoogleIdentityVerifier.Identity("sub-1", "asha.rao@example.com", "Asha Rao"));
        when(auth.issue(any(AuthUser.class), anyString())).thenReturn(issued);
        when(users.save(any(AuthUser.class))).thenAnswer(i -> i.getArgument(0));
        service = new GoogleAuthService(verifier, users, roles, encoder, profiles, mock(AuditService.class), auth);
    }

    @Test
    void newGoogleUserGetsAVerifiedCustomerAccount() {
        when(profiles.createProfile("Asha Rao", "asha.rao@example.com", "98765 43210")).thenReturn(7L);
        assertEquals(issued, service.signIn("tok", "98765 43210", "1.1.1.1"));
        ArgumentCaptor<AuthUser> saved = ArgumentCaptor.forClass(AuthUser.class);
        verify(users).save(saved.capture());
        AuthUser u = saved.getValue();
        assertEquals("asha.rao", u.getUsername());
        assertEquals("sub-1", u.getGoogleSub());
        assertEquals(7L, u.getCustomerId());
        assertTrue(u.isEmailVerified());
        assertNotNull(u.getPasswordHash());
    }

    @Test
    void returningGoogleUserSignsInWithoutCreatingAnything() {
        AuthUser existing = new AuthUser("asha", "asha.rao@example.com", "h", false);
        when(users.findByGoogleSub("sub-1")).thenReturn(Optional.of(existing));
        assertEquals(issued, service.signIn("tok", null, "1.1.1.1"));
        verify(profiles, never()).createProfile(anyString(), anyString(), anyString());
        verify(users, never()).save(any());
    }

    @Test
    void aDeactivatedAccountCannotSignInWithGoogle() {
        AuthUser existing = new AuthUser("asha", "asha.rao@example.com", "h", false);
        existing.setStatus(UserStatus.DISABLED);
        when(users.findByGoogleSub("sub-1")).thenReturn(Optional.of(existing));
        assertThrows(ApiException.class, () -> service.signIn("tok", null, "1.1.1.1"));
        verify(auth, never()).issue(any(), anyString());
    }

    @Test
    void anExistingPasswordAccountWithTheSameEmailIsNeverMergedAutomatically() {
        when(users.existsByEmailIgnoreCase("asha.rao@example.com")).thenReturn(true);
        ApiException e = assertThrows(ApiException.class, () -> service.signIn("tok", "98765 43210", "1.1.1.1"));
        assertEquals("EMAIL_ALREADY_REGISTERED", e.code());
        verify(users, never()).save(any());
    }

    @Test
    void aNewUserMustGiveAValidPhoneNumber() {
        assertEquals("PHONE_REQUIRED", assertThrows(ApiException.class, () -> service.signIn("tok", " ", "1.1.1.1")).code());
        assertEquals("INVALID_PHONE", assertThrows(ApiException.class, () -> service.signIn("tok", "call me", "1.1.1.1")).code());
        verify(profiles, never()).createProfile(anyString(), anyString(), anyString());
    }

    @Test
    void usernameCollisionsGetASuffix() {
        when(users.existsByUsernameIgnoreCase("asha.rao")).thenReturn(true);
        when(profiles.createProfile(anyString(), anyString(), anyString())).thenReturn(8L);
        service.signIn("tok", "98765 43210", "1.1.1.1");
        ArgumentCaptor<AuthUser> saved = ArgumentCaptor.forClass(AuthUser.class);
        verify(users).save(saved.capture());
        assertTrue(saved.getValue().getUsername().startsWith("asha.rao") && saved.getValue().getUsername().length() > 8);
    }
}
