package com.securepay.auth.service;

import com.securepay.auth.config.AuthProperties;
import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.repository.AuthUserRepository;
import com.securepay.auth.repository.RoleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Secure first-administrator provisioning. There are NO built-in credentials: an ADMIN is created only if none
 * exists AND auth.bootstrap.* is supplied (environment). The account must change its password at first login.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AuthUserRepository users;
    private final RoleRepository roles;
    private final PasswordEncoder encoder;
    private final AuthProperties props;
    private final AuditService audit;

    public AdminBootstrap(AuthUserRepository users, RoleRepository roles, PasswordEncoder encoder,
                          AuthProperties props, AuditService audit) {
        this.users = users;
        this.roles = roles;
        this.encoder = encoder;
        this.props = props;
        this.audit = audit;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.countActiveWithRole("ADMIN") > 0) {
            return;
        }
        var b = props.bootstrap();
        if (b.adminUsername() == null || b.adminUsername().isBlank() || b.adminPassword() == null || b.adminPassword().isBlank()) {
            log.warn("No administrator exists and no bootstrap admin is configured. Set AUTH_BOOTSTRAP_ADMIN_USERNAME, "
                    + "AUTH_BOOTSTRAP_ADMIN_PASSWORD (and optionally AUTH_BOOTSTRAP_ADMIN_EMAIL) to provision one.");
            return;
        }
        PasswordPolicy.require(b.adminPassword(), b.adminUsername());
        String email = b.adminEmail() == null || b.adminEmail().isBlank() ? b.adminUsername() + "@securepay.local" : b.adminEmail();
        AuthUser admin = new AuthUser(b.adminUsername().trim(), email.trim().toLowerCase(), encoder.encode(b.adminPassword()), true);
        admin.getRoles().add(roles.findByName("ADMIN").orElseThrow(() -> new IllegalStateException("ADMIN role missing")));
        users.save(admin);
        audit.record("system", "BOOTSTRAP_ADMIN", admin.getUsername(), "SUCCESS", "password change required at first login", null);
        log.info("Bootstrap administrator '{}' created; it must change its password at first login.", admin.getUsername());
    }
}
