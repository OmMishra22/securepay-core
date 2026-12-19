package com.securepay.user.controller;

import com.securepay.user.exception.ConflictException;
import com.securepay.user.model.CreateUserRequest;
import com.securepay.user.model.UserResponse;
import com.securepay.user.repository.UserRepository;
import com.securepay.user.service.BalanceService;
import jakarta.validation.Valid;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Service-to-service endpoint used by auth-service to create the banking profile for a new customer. Not for
 * end users: guarded by the shared INTERNAL_SECRET (constant-time compare) and not routed publicly. An existing
 * email is refused, so a registration can never attach itself to someone else's profile.
 */
@RestController
@RequestMapping("/internal/profiles")
public class InternalProfileController {
    private final UserRepository users;
    private final BalanceService balances;
    private final String secret;

    public InternalProfileController(UserRepository users, BalanceService balances, Environment env) {
        this.users = users;
        this.balances = balances;
        this.secret = env.getRequiredProperty("INTERNAL_SECRET");
    }

    @PostMapping
    public ResponseEntity<UserResponse> create(@RequestHeader(value = "X-Internal-Secret", required = false) String presented,
                                               @Valid @RequestBody CreateUserRequest request) {
        if (!authorised(presented)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (users.findByEmail(request.email()).isPresent()) {
            throw new ConflictException("A profile with this email already exists");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(balances.createUser(request));
    }

    /** Where to send mail for a customer. Used only by notification-service; the address never travels in events. */
    @GetMapping("/{id}/contact")
    public ResponseEntity<ContactView> contact(@PathVariable Long id,
                                               @RequestHeader(value = "X-Internal-Secret", required = false) String presented) {
        if (!authorised(presented)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return users.findById(id)
                .map(u -> ResponseEntity.ok(new ContactView(u.getName(), u.getEmail())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    public record ContactView(String name, String email) {
    }

    private boolean authorised(String presented) {
        return presented != null && MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8));
    }
}
