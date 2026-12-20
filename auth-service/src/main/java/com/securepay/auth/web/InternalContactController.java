package com.securepay.auth.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import com.securepay.auth.repository.AuthUserRepository;

/**
 * Where to send mail for a customer, for notification-service only. The address is returned only once it is verified;
 * otherwise {@code email} is null and nothing may be mailed. Guarded by the shared internal secret and not routed by
 * the gateway.
 */
@RestController
public class InternalContactController {
    public record Contact(String name, String email, boolean verified) {
    }

    private final AuthUserRepository users;
    private final byte[] secret;

    public InternalContactController(AuthUserRepository users, @Value("${INTERNAL_SECRET:}") String secret) {
        this.users = users;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/internal/users/by-customer/{customerId}/contact")
    public ResponseEntity<Contact> contact(@PathVariable Long customerId,
                                           @RequestHeader(value = "X-Internal-Secret", required = false) String presented) {
        if (secret.length == 0 || presented == null || !MessageDigest.isEqual(secret, presented.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(401).build();
        }
        return users.findByCustomerId(customerId)
                .map(u -> ResponseEntity.ok(new Contact(u.getUsername(), u.isEmailVerified() ? u.getEmail() : null, u.isEmailVerified())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
