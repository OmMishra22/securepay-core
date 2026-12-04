package com.securepay.auth.service;

import com.securepay.auth.domain.AuditEntry;
import com.securepay.auth.repository.AuditRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Append-only audit trail. Never throws: auditing must not break the audited operation. */
@Service
public class AuditService {
    private static final Logger log = LoggerFactory.getLogger(AuditService.class);
    private final AuditRepository repository;

    public AuditService(AuditRepository repository) {
        this.repository = repository;
    }

    public void record(String actor, String action, String target, String outcome, String detail, String ip) {
        try {
            repository.save(new AuditEntry(actor, action, target, outcome, detail, ip));
        } catch (RuntimeException e) {
            log.error("AUDIT WRITE FAILED action={} actor={} target={}: {}", action, actor, target, e.toString());
        }
    }
}
