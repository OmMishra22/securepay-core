package com.securepay.config.web;

import com.securepay.config.service.ApiException;
import com.securepay.config.service.ConfigService;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/** Service-to-service read of one module's parameters, guarded by the shared INTERNAL_SECRET (constant-time compare). */
@RestController
@RequestMapping("/internal/config")
public class InternalConfigController {
    private final ConfigService service;
    private final byte[] secret;

    public InternalConfigController(ConfigService service, Environment env) {
        this.service = service;
        this.secret = env.getRequiredProperty("INTERNAL_SECRET").getBytes(StandardCharsets.UTF_8);
    }

    public record Entry(String key, String value, String type, long version) {
    }

    @GetMapping("/{module}")
    public List<Entry> module(@PathVariable String module, @RequestHeader(value = "X-Internal-Secret", required = false) String presented) {
        if (presented == null || !MessageDigest.isEqual(secret, presented.getBytes(StandardCharsets.UTF_8))) {
            throw ApiException.unauthorized("INVALID_SECRET", "Invalid internal secret");
        }
        return service.module(module).stream()
                .map(p -> new Entry(p.getKey(), p.getValue(), p.getValueType().name(), p.getVersion())).toList();
    }
}
