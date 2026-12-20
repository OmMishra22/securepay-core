package com.securepay.auth.web;

import com.securepay.auth.domain.AuditEntry;
import com.securepay.auth.domain.Role;
import com.securepay.auth.repository.AuditRepository;
import com.securepay.auth.service.UserAdminService;
import com.securepay.auth.web.dto.Requests;
import com.securepay.auth.web.dto.UserView;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Every endpoint enforces its own permission server-side (the UI hiding a button is not security). */
@RestController
@RequestMapping("/admin")
public class AdminController {
    private final UserAdminService admin;
    private final AuditRepository audit;
    private final com.securepay.auth.service.EmailVerificationService verification;

    public AdminController(UserAdminService admin, AuditRepository audit, com.securepay.auth.service.EmailVerificationService verification) {
        this.admin = admin;
        this.audit = audit;
        this.verification = verification;
    }

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('USER_READ')")
    public Page<UserView> list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return admin.list(PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100))).map(UserView::of);
    }

    @GetMapping("/users/{id}")
    @PreAuthorize("hasAuthority('USER_READ')")
    public UserView get(@PathVariable Long id) {
        return UserView.of(admin.get(id));
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('USER_READ')")
    public List<Map<String, Object>> roles() {
        return admin.listRoles().stream()
                .map(r -> Map.<String, Object>of("name", r.getName(), "description", String.valueOf(r.getDescription()),
                        "permissions", r.getPermissions().stream().sorted().toList()))
                .toList();
    }

    @PostMapping("/users")
    @PreAuthorize("hasAuthority('USER_WRITE')")
    public ResponseEntity<UserView> create(@Valid @RequestBody Requests.CreateUser r, @AuthenticationPrincipal Jwt jwt) {
        if (r.roles() != null && !r.roles().isEmpty() && !hasRoleAssign(jwt)) {
            throw com.securepay.auth.service.ApiException.forbidden("ROLE_ASSIGN_REQUIRED", "Assigning roles requires ROLE_ASSIGN");
        }
        var created = admin.create(r.username(), r.email(), r.temporaryPassword(), r.roles(), r.fullName(), r.phone(), actor(jwt));
        verification.sendBestEffort(created);
        return ResponseEntity.status(HttpStatus.CREATED).body(UserView.of(created));
    }

    @PostMapping("/users/{id}/deactivate")
    @PreAuthorize("hasAuthority('USER_WRITE')")
    public UserView deactivate(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return UserView.of(admin.deactivate(id, Long.valueOf(jwt.getSubject()), actor(jwt)));
    }

    @PostMapping("/users/{id}/activate")
    @PreAuthorize("hasAuthority('USER_WRITE')")
    public UserView activate(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return UserView.of(admin.activate(id, actor(jwt)));
    }

    @PostMapping("/users/{id}/unlock")
    @PreAuthorize("hasAuthority('USER_WRITE')")
    public UserView unlock(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return UserView.of(admin.unlock(id, actor(jwt)));
    }

    @PostMapping("/users/{id}/reset-password")
    @PreAuthorize("hasAuthority('USER_WRITE')")
    public ResponseEntity<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody Requests.ResetPassword r,
                                              @AuthenticationPrincipal Jwt jwt) {
        admin.resetPassword(id, r.temporaryPassword(), actor(jwt));
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{id}/roles")
    @PreAuthorize("hasAuthority('ROLE_ASSIGN')")
    public UserView setRoles(@PathVariable Long id, @RequestBody Requests.SetRoles r, @AuthenticationPrincipal Jwt jwt) {
        return UserView.of(admin.setRoles(id, r.roles(), Long.valueOf(jwt.getSubject()), actor(jwt)));
    }

    @GetMapping("/audit")
    @PreAuthorize("hasAuthority('AUDIT_READ')")
    public Page<AuditEntry> audit(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size,
                                  @RequestParam(required = false) String actor, @RequestParam(required = false) String action,
                                  @RequestParam(required = false) String outcome) {
        return audit.search(blankToNull(actor), blankToNull(action), blankToNull(outcome),
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)));
    }

    private static String actor(Jwt jwt) {
        return jwt.getClaimAsString("username");
    }

    private static boolean hasRoleAssign(Jwt jwt) {
        List<String> perms = jwt.getClaimAsStringList("permissions");
        return perms != null && perms.contains("ROLE_ASSIGN");
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
