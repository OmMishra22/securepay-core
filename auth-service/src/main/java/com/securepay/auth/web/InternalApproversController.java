package com.securepay.auth.web;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.repository.AuthUserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;

/**
 * Who should be told that something is waiting for approval, for notification-service only. Returns confirmed
 * addresses of active users holding one approval permission (an allow-list, so this cannot be used to list arbitrary
 * groups of users), minus the person who made the request. Guarded by the shared internal secret; not routed by the gateway.
 */
@RestController
public class InternalApproversController {
    static final Set<String> ALLOWED = Set.of("FUNDING_APPROVE", "PAYMENT_REVERSE_APPROVE", "CONFIG_APPROVE");

    public record Approvers(List<String> emails) {
    }

    private final AuthUserRepository users;
    private final byte[] secret;

    public InternalApproversController(AuthUserRepository users, @Value("${INTERNAL_SECRET:}") String secret) {
        this.users = users;
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping("/internal/approvers")
    public ResponseEntity<Approvers> approvers(@RequestParam String permission,
                                               @RequestParam(required = false) Long excludeUserId,
                                               @RequestHeader(value = "X-Internal-Secret", required = false) String presented) {
        if (secret.length == 0 || presented == null || !MessageDigest.isEqual(secret, presented.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(401).build();
        }
        if (!ALLOWED.contains(permission)) {
            return ResponseEntity.badRequest().build();
        }
        List<String> emails = users.findNotifiableWithPermission(permission).stream()
                .filter(u -> excludeUserId == null || !excludeUserId.equals(u.getId()))
                .map(AuthUser::getEmail)
                .distinct()
                .toList();
        return ResponseEntity.ok(new Approvers(emails));
    }
}
