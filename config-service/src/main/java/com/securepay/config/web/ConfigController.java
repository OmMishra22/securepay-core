package com.securepay.config.web;

import com.securepay.config.domain.*;
import com.securepay.config.service.ConfigService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

/** Human-facing parameter management. Reads need CONFIG_READ; the maker needs CONFIG_REQUEST, the checker CONFIG_APPROVE. */
@RestController
@RequestMapping("/config")
public class ConfigController {
    private final ConfigService service;

    public ConfigController(ConfigService service) {
        this.service = service;
    }

    public record PropertyView(String module, String key, String value, String type, String description,
                               long version, String updatedBy, Instant updatedAt) {
        static PropertyView of(SysProperty p) {
            return new PropertyView(p.getModule(), p.getKey(), p.getValue(), p.getValueType().name(), p.getDescription(),
                    p.getVersion(), p.getUpdatedBy(), p.getUpdatedAt());
        }
    }

    public record ChangeView(Long id, String module, String key, String newValue, String reason, String status, String maker,
                             String checker, String decisionNote, Instant createdAt, Instant decidedAt, Instant expiresAt) {
        static ChangeView of(ChangeRequest c) {
            return new ChangeView(c.getId(), c.getModule(), c.getKey(), c.getNewValue(), c.getReason(), c.getStatus().name(),
                    c.getMakerName(), c.getCheckerName(), c.getDecisionNote(), c.getCreatedAt(), c.getDecidedAt(), c.getExpiresAt());
        }
    }

    public record ChangeBody(@NotBlank @Size(max = 40) String module, @NotBlank @Size(max = 80) String key,
                             @NotBlank @Size(max = 500) String value, @NotBlank @Size(max = 200) String reason) {
    }

    public record DecisionBody(@Size(max = 200) String note) {
    }

    @GetMapping
    @PreAuthorize("hasAuthority('CONFIG_READ')")
    public List<PropertyView> all() {
        return service.all().stream().map(PropertyView::of).toList();
    }

    @GetMapping("/{module}/{key}/history")
    @PreAuthorize("hasAuthority('CONFIG_READ')")
    public List<PropertyHistory> history(@PathVariable String module, @PathVariable String key) {
        return service.history(module, key);
    }

    @PostMapping("/changes")
    @PreAuthorize("hasAuthority('CONFIG_REQUEST')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ChangeView request(@Valid @RequestBody ChangeBody body, @AuthenticationPrincipal Jwt jwt) {
        return ChangeView.of(service.request(body.module(), body.key(), body.value(), body.reason(), jwt.getSubject(), name(jwt)));
    }

    @GetMapping("/changes")
    @PreAuthorize("hasAnyAuthority('CONFIG_REQUEST', 'CONFIG_APPROVE', 'CONFIG_READ')")
    public List<ChangeView> changes(@RequestParam(required = false) ChangeStatus status, @RequestParam(defaultValue = "50") int size) {
        return service.list(status, size).stream().map(ChangeView::of).toList();
    }

    @PostMapping("/changes/{id}/approve")
    @PreAuthorize("hasAuthority('CONFIG_APPROVE')")
    public ChangeView approve(@PathVariable Long id, @Valid @RequestBody(required = false) DecisionBody body, @AuthenticationPrincipal Jwt jwt) {
        return ChangeView.of(service.approve(id, jwt.getSubject(), name(jwt), body == null ? null : body.note()));
    }

    @PostMapping("/changes/{id}/reject")
    @PreAuthorize("hasAuthority('CONFIG_APPROVE')")
    public ChangeView reject(@PathVariable Long id, @Valid @RequestBody DecisionBody body, @AuthenticationPrincipal Jwt jwt) {
        return ChangeView.of(service.reject(id, jwt.getSubject(), name(jwt), body.note()));
    }

    private static String name(Jwt jwt) {
        String n = jwt.getClaimAsString("username");
        return n == null ? jwt.getSubject() : n;
    }
}
