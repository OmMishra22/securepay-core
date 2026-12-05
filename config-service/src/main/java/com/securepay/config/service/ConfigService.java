package com.securepay.config.service;

import com.securepay.config.domain.*;
import com.securepay.config.repository.ChangeRequestRepository;
import com.securepay.config.repository.PropertyHistoryRepository;
import com.securepay.config.repository.SysPropertyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Parameter store with maker-checker. A change is applied ONLY by approval, in the same local transaction as the
 * decision and its history row, so a property can never change without an approved request and a history entry.
 */
@Service
public class ConfigService {
    private static final Logger log = LoggerFactory.getLogger(ConfigService.class);

    private final SysPropertyRepository properties;
    private final PropertyHistoryRepository history;
    private final ChangeRequestRepository changes;
    private final Duration expiry;

    public ConfigService(SysPropertyRepository properties, PropertyHistoryRepository history, ChangeRequestRepository changes,
                         @Value("${config.change-expiry-hours:24}") long expiryHours) {
        this.properties = properties;
        this.history = history;
        this.changes = changes;
        this.expiry = Duration.ofHours(expiryHours);
    }

    @Transactional(readOnly = true)
    public List<SysProperty> module(String module) {
        return properties.findByModuleOrderByKeyAsc(module);
    }

    @Transactional(readOnly = true)
    public List<SysProperty> all() {
        return properties.findAllByOrderByModuleAscKeyAsc();
    }

    @Transactional(readOnly = true)
    public List<PropertyHistory> history(String module, String key) {
        return history.findByModuleAndKeyOrderByIdDesc(module, key);
    }

    @Transactional
    public ChangeRequest request(String module, String key, String rawValue, String reason, String makerId, String makerName) {
        if (reason == null || reason.isBlank()) {
            throw ApiException.badRequest("REASON_REQUIRED", "A reason is required");
        }
        SysProperty p = properties.findByModuleAndKey(module, key)
                .orElseThrow(() -> ApiException.notFound("Unknown property " + module + "/" + key));
        String value = PropertyValidator.normalize(p.getValueType(), rawValue, p.getMinValue(), p.getMaxValue());
        if (value.equals(p.getValue())) {
            throw ApiException.badRequest("NO_CHANGE", "The property already has this value");
        }
        changes.expireOverdue(Instant.now());
        try {
            ChangeRequest saved = changes.saveAndFlush(new ChangeRequest(module, key, value, p.getVersion(), reason.trim(),
                    makerId, makerName, Instant.now().plus(expiry)));
            log.info("Config change requested id={} {}/{} by {}", saved.getId(), module, key, makerName);
            return saved;
        } catch (DataIntegrityViolationException pending) {
            throw ApiException.conflict("ALREADY_PENDING", "A change for " + module + "/" + key + " is already pending");
        }
    }

    @Transactional
    public ChangeRequest approve(Long id, String checkerId, String checkerName, String note) {
        decide(id, ChangeStatus.APPROVED, checkerId, checkerName, note);
        ChangeRequest c = changes.findById(id).orElseThrow();
        SysProperty p = properties.lockByModuleAndKey(c.getModule(), c.getKey())
                .orElseThrow(() -> ApiException.notFound("Property vanished"));
        if (p.getVersion() != c.getBaseVersion()) {
            // Rolls back the decision too: the request stays PENDING and the maker must re-request on the new base.
            throw ApiException.conflict("STALE_REQUEST", "The property changed after this request was made; request again");
        }
        String old = p.getValue();
        p.apply(c.getNewValue(), c.getMakerName());
        properties.save(p);
        history.save(new PropertyHistory(c.getModule(), c.getKey(), old, c.getNewValue(), p.getVersion(),
                c.getMakerName(), checkerName, c.getReason()));
        log.info("Config change approved id={} {}/{} {} -> {} (maker={}, checker={})", id, c.getModule(), c.getKey(),
                old, c.getNewValue(), c.getMakerName(), checkerName);
        return c;
    }

    @Transactional
    public ChangeRequest reject(Long id, String checkerId, String checkerName, String note) {
        if (note == null || note.isBlank()) {
            throw ApiException.badRequest("NOTE_REQUIRED", "A note is required when rejecting");
        }
        decide(id, ChangeStatus.REJECTED, checkerId, checkerName, note.trim());
        return changes.findById(id).orElseThrow();
    }

    @Transactional
    public List<ChangeRequest> list(ChangeStatus status, int size) {
        changes.expireOverdue(Instant.now());
        PageRequest page = PageRequest.of(0, Math.min(Math.max(size, 1), 200));
        return status == null ? changes.findAllByOrderByIdDesc(page) : changes.findByStatusOrderByIdDesc(status, page);
    }

    private void decide(Long id, ChangeStatus outcome, String checkerId, String checkerName, String note) {
        if (changes.decide(id, outcome, checkerId, checkerName, note == null ? null : note.trim(), Instant.now()) == 1) {
            return;
        }
        ChangeRequest c = changes.findById(id).orElseThrow(() -> ApiException.notFound("Change request " + id + " not found"));
        if (c.getStatus() == ChangeStatus.PENDING && c.getMakerId().equals(checkerId)) {
            throw ApiException.forbidden("SELF_APPROVAL", "The maker of a change cannot decide it (maker-checker)");
        }
        if (c.getStatus() == ChangeStatus.PENDING) {
            throw ApiException.conflict("EXPIRED", "Change request " + id + " has expired");
        }
        throw ApiException.conflict("ALREADY_DECIDED", "Change request " + id + " is already " + c.getStatus());
    }
}
