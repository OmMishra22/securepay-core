package com.securepay.user.service;

import com.securepay.user.exception.ConflictException;
import com.securepay.user.exception.ForbiddenOperationException;
import com.securepay.user.exception.ResourceNotFoundException;
import com.securepay.user.exception.ServiceUnavailableException;
import com.securepay.user.exception.ValidationException;
import com.securepay.user.model.CustomerFundingView;
import com.securepay.user.model.FundingRequest;
import com.securepay.user.model.FundingStatus;
import com.securepay.user.model.FundingView;
import com.securepay.user.model.User;
import com.securepay.user.repository.FundingRequestRepository;
import com.securepay.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Funding by approval (maker-checker). A maker proposes a credit; a different person decides it. Approval and the
 * ledger credit are separate steps on purpose: the credit uses the ledger reference DEPOSIT:FUNDING-{id}, so it is
 * exactly-once however many times it is retried, and a timeout is never treated as "it did not happen".
 */
@Service
public class FundingService {
    private static final Logger log = LoggerFactory.getLogger(FundingService.class);

    private final FundingRequestRepository requests;
    private final UserRepository users;
    private final BalanceService balances;
    private final BigDecimal maxAmount;
    private final Duration expiry;
    private final BigDecimal customerMaxAmount;
    private final int customerMaxPending;

    public FundingService(FundingRequestRepository requests, UserRepository users, BalanceService balances,
                          @Value("${securepay.funding.max-amount:1000000.00}") BigDecimal maxAmount,
                          @Value("${securepay.funding.expiry-hours:24}") long expiryHours,
                          @Value("${securepay.funding.customer-max-amount:100000.00}") BigDecimal customerMaxAmount,
                          @Value("${securepay.funding.customer-max-pending:3}") int customerMaxPending) {
        this.requests = requests;
        this.users = users;
        this.balances = balances;
        this.maxAmount = maxAmount;
        this.expiry = Duration.ofHours(expiryHours);
        this.customerMaxAmount = customerMaxAmount;
        this.customerMaxPending = customerMaxPending;
    }

    public FundingView request(Long customerId, BigDecimal amount, String reason, String makerId, String makerName) {
        if (amount == null || amount.signum() <= 0) throw new ValidationException("Amount must be greater than 0");
        if (amount.scale() > 2) throw new ValidationException("Amount can have at most two decimals");
        if (amount.compareTo(maxAmount) > 0) throw new ValidationException("Amount exceeds the funding limit of " + maxAmount.toPlainString());
        if (reason == null || reason.isBlank()) throw new ValidationException("A reason is required");
        User customer = users.findById(customerId).orElseThrow(() -> new ResourceNotFoundException("No customer found with ID " + customerId));
        FundingRequest saved = requests.save(new FundingRequest(customerId, amount, reason.trim(), makerId, makerName, Instant.now().plus(expiry)));
        log.info("Funding requested id={} customer={} amount={} maker={}", saved.getId(), customerId, amount, makerName);
        return FundingView.of(saved, customer.getName());
    }

    /**
     * A customer asks for money to be added to their own account. The customer id comes from the caller's token, never
     * from the request, so nobody can file for someone else. This only proposes: a staff approver must still decide it
     * (the maker is the customer, so the maker-checker rule is unchanged), and the credit is posted exactly once.
     * The pending cap is an abuse limit, not a financial invariant, so a rare race that lets one extra through is harmless.
     */
    public CustomerFundingView requestOwn(Long customerId, String makerId, String makerName, BigDecimal amount, String reason) {
        if (amount != null && amount.compareTo(customerMaxAmount) > 0) {
            throw new ValidationException("A single request can be for at most " + customerMaxAmount.toPlainString());
        }
        requests.expireOverdue(Instant.now());
        if (requests.countByCustomerIdAndStatus(customerId, FundingStatus.PENDING) >= customerMaxPending) {
            throw new ConflictException("You already have " + customerMaxPending + " requests waiting for approval. Wait for a decision before filing another.");
        }
        return CustomerFundingView.from(request(customerId, amount, reason, makerId, makerName));
    }

    public List<CustomerFundingView> listOwn(Long customerId, int size) {
        requests.expireOverdue(Instant.now());
        PageRequest page = PageRequest.of(0, Math.min(Math.max(size, 1), 100));
        return requests.findByCustomerIdOrderByIdDesc(customerId, page).stream().map(CustomerFundingView::of).toList();
    }

    /** Checker step: win the decision atomically, then post the credit. */
    public FundingView approve(Long id, String checkerId, String checkerName, String note) {
        decide(id, FundingStatus.APPROVED, checkerId, checkerName, note);
        log.info("Funding approved id={} checker={}", id, checkerName);
        return post(id);
    }

    /** Retries the credit of an approved request. Safe to repeat: the ledger reference makes it exactly-once. */
    public FundingView complete(Long id) {
        FundingRequest f = get(id);
        if (f.getStatus() == FundingStatus.POSTED) return view(f);
        if (f.getStatus() != FundingStatus.APPROVED) {
            throw new ConflictException("Funding request " + id + " is " + f.getStatus() + ", so there is nothing to complete");
        }
        return post(id);
    }

    public FundingView reject(Long id, String checkerId, String checkerName, String note) {
        if (note == null || note.isBlank()) throw new ValidationException("A note is required when rejecting");
        decide(id, FundingStatus.REJECTED, checkerId, checkerName, note);
        log.info("Funding rejected id={} checker={}", id, checkerName);
        return view(get(id));
    }

    public List<FundingView> list(FundingStatus status, int size) {
        requests.expireOverdue(Instant.now());
        PageRequest page = PageRequest.of(0, Math.min(Math.max(size, 1), 200));
        return (status == null ? requests.findAllByOrderByIdDesc(page) : requests.findByStatusOrderByIdDesc(status, page))
                .stream().map(this::view).toList();
    }

    private FundingView post(Long id) {
        FundingRequest f = get(id);
        try {
            balances.performDeposit(f.getCustomerId(), f.getAmount(), "Approved funding #" + id + ": " + f.getReason(), "FUNDING-" + id);
        } catch (RuntimeException e) {
            log.error("Funding {} approved but credit not confirmed: {}", id, e.toString());
            throw new ServiceUnavailableException("Funding request " + id + " is approved, but the credit is not confirmed yet. "
                    + "Use Complete to retry; it is safe to repeat and can never credit twice.");
        }
        requests.markPosted(id, Instant.now());
        log.info("Funding posted id={} customer={} amount={}", id, f.getCustomerId(), f.getAmount());
        return view(get(id));
    }

    private void decide(Long id, FundingStatus outcome, String checkerId, String checkerName, String note) {
        int won = requests.decide(id, outcome, checkerId, checkerName, note == null ? null : note.trim(), Instant.now());
        if (won == 1) return;
        FundingRequest current = get(id);
        if (current.getStatus() == FundingStatus.PENDING && current.getMakerId().equals(checkerId)) {
            throw new ForbiddenOperationException("You filed this request, so someone else must decide it (maker-checker)");
        }
        if (current.getStatus() == FundingStatus.PENDING) { // pending but the conditional update lost: it has expired
            requests.expireOverdue(Instant.now());
            throw new ConflictException("Funding request " + id + " has expired");
        }
        throw new ConflictException("Funding request " + id + " is already " + current.getStatus());
    }

    private FundingRequest get(Long id) {
        return requests.findById(id).orElseThrow(() -> new ResourceNotFoundException("Funding request " + id + " not found"));
    }

    private FundingView view(FundingRequest f) {
        return FundingView.of(f, users.findById(f.getCustomerId()).map(User::getName).orElse(null));
    }
}
