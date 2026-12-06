package com.securepay.user.controller;

import com.securepay.user.exception.ResourceNotFoundException;
import com.securepay.user.exception.ValidationException;
import com.securepay.user.model.CreateUserRequest;
import com.securepay.user.model.DepositRequest;
import com.securepay.user.model.User;
import com.securepay.user.model.UserPaymentRequest;
import com.securepay.user.model.UserPaymentResponse;
import com.securepay.user.model.UserResponse;
import com.securepay.user.repository.UserRepository;
import com.securepay.user.service.BalanceService;
import com.securepay.user.service.PaymentClient;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/users")
public class UserController {
    private final UserRepository userRepository;
    private final PaymentClient paymentClient;
    private final BalanceService balanceService;

    public UserController(UserRepository userRepository, PaymentClient paymentClient, BalanceService balanceService) {
        this.userRepository = userRepository;
        this.paymentClient = paymentClient;
        this.balanceService = balanceService;
    }

    /**
     * Create a new user with validation and email uniqueness.
     * If initial balance > 0, a double-entry deposit is recorded in the ledger:
     *   DEBIT  SYSTEM account (userId=0)
     *   CREDIT new user account
     */
    @PreAuthorize("hasAuthority('USER_WRITE')")
    @PostMapping
    public ResponseEntity<UserResponse> createUser(@Valid @RequestBody CreateUserRequest request) {
        // Check for duplicate email
        if (userRepository.findByEmail(request.email()).isPresent()) {
            throw new ValidationException("User with email " + request.email() + " already exists");
        }

        return new ResponseEntity<>(balanceService.createUser(request), HttpStatus.CREATED);
    }

    /**
     * Get all users
     */
    @PreAuthorize("hasAuthority('USER_READ')")
    @GetMapping
    public ResponseEntity<List<User>> getAllUsers() {
        List<User> users = userRepository.findAll();
        return ResponseEntity.ok(users);
    }

    /**
     * Get a specific user
     */
    @PreAuthorize("hasAuthority('USER_READ') or (hasAuthority('ACCOUNT_READ_OWN') and @ownership.owns(authentication, #id))")
    @GetMapping("/{id}")
    public ResponseEntity<User> getUser(@PathVariable Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + id));
        return ResponseEntity.ok(user);
    }

    /**
     * Get user's current balance (calculated from ledger entries)
     */
    @PreAuthorize("hasAuthority('LEDGER_READ_ANY') or (hasAuthority('ACCOUNT_READ_OWN') and @ownership.owns(authentication, #id))")
    @GetMapping("/{id}/balance")
    public ResponseEntity<Map<String, Object>> getUserBalance(@PathVariable Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + id));

        BigDecimal balance = balanceService.calculateBalance(id);
        
        Map<String, Object> response = new HashMap<>();
        response.put("userId", id);
        response.put("name", user.getName());
        response.put("email", user.getEmail());
        response.put("balance", balance);
        response.put("timestamp", System.currentTimeMillis());

        return ResponseEntity.ok(response);
    }

    /** The authoritative statement: everything the ledger has posted to this customer's account. */
    @PreAuthorize("hasAuthority('LEDGER_READ_ANY') or (hasAuthority('ACCOUNT_READ_OWN') and @ownership.owns(authentication, #id))")
    @GetMapping("/{id}/statement")
    public java.util.List<com.securepay.user.service.LedgerClient.StatementLine> statement(@PathVariable Long id,
                                                                                         @RequestParam(defaultValue = "50") int size) {
        return balanceService.statement(id, size);
    }

    /**
     * Deposit funds into a user's account.
     * Uses double-entry bookkeeping:
     *   DEBIT  SYSTEM account (userId=0) — money enters the platform from external source
     *   CREDIT user account              — money is added to user's wallet
     *
     * Example request:
     *   POST /users/1/deposit
     *   { "amount": 5000.00, "description": "Bank transfer deposit" }
     */
    // Customers must never credit their own account. FUNDING_POST is granted to no role: it is reserved for the
    // approved-funding workflow (maker-checker), which will post through BalanceService instead of this endpoint.
    @PreAuthorize("hasAuthority('FUNDING_POST')")
    @PostMapping("/{id}/deposit")
    public ResponseEntity<Map<String, Object>> depositFunds(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody DepositRequest request) {

        // Verify user exists
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + id));

        String description = request.getDescription();
        if (description == null || description.isBlank()) {
            description = "Manual deposit";
        }

        // Perform double-entry deposit: DEBIT SYSTEM → CREDIT User
        balanceService.performDeposit(id, request.getAmount(), description, idempotencyKey);
        BigDecimal newBalance = balanceService.balanceOrNull(id);

        Map<String, Object> response = new HashMap<>();
        response.put("userId", id);
        response.put("name", user.getName());
        response.put("depositAmount", request.getAmount());
        response.put("description", description);
        response.put("newBalance", newBalance);
        response.put("message", "Deposit successful");
        response.put("timestamp", System.currentTimeMillis());

        return new ResponseEntity<>(response, HttpStatus.OK);
    }

    /**
     * Get the SYSTEM account balance (platform liability).
     * The absolute value of this number = total money deposited across all users.
     */
    @PreAuthorize("hasAuthority('LEDGER_READ_ANY')")
    @GetMapping("/system/balance")
    public ResponseEntity<Map<String, Object>> getSystemBalance() {
        BigDecimal systemBalance = balanceService.getSystemAccountBalance();

        Map<String, Object> response = new HashMap<>();
        response.put("systemAccountId", 0);
        response.put("systemBalance", systemBalance);
        response.put("totalPlatformDeposits", systemBalance.abs());
        response.put("description", "SYSTEM account balance represents total platform liability. "
                + "Its absolute value equals the total money deposited across all users.");
        response.put("timestamp", System.currentTimeMillis());

        return ResponseEntity.ok(response);
    }

    /**
     * Initiate a payment from one user to another
     */
    @PreAuthorize("hasAuthority('PAYMENT_CREATE_OWN') and @ownership.owns(authentication, #id)")
    @PostMapping("/{id}/payments")
    public ResponseEntity<UserPaymentResponse> initiatePayment(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody UserPaymentRequest request) {
        
        // Verify user exists
        User fromUser = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + id));

        // One logical payment = one key. Header wins, then body correlationId. With neither, a key is generated:
        // the response returns it, but a client that never saw it cannot dedupe its own retry.
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            request.setCorrelationId(idempotencyKey.trim());
        } else if (request.getCorrelationId() == null || request.getCorrelationId().isBlank()) {
            request.setCorrelationId("pay-" + java.util.UUID.randomUUID());
        }

        // Validate that fromUserId matches the path parameter
        if (!id.equals(request.getFromUserId())) {
            request.setFromUserId(id);
        }

        // Validate that recipient user exists
        User toUser = userRepository.findById(request.getToUserId())
                .orElseThrow(() -> new ResourceNotFoundException("Recipient user not found with ID: " + request.getToUserId()));

        // The ledger enforces sufficient funds atomically under a row lock; a pre-check here would only be
        // a racy duplicate of that rule, so the payment is submitted directly.
        UserPaymentResponse response = paymentClient.initiate(request);
        if (response != null) {
            response.setToUserBalance(null); // never reveal the recipient's balance to the sender
        }
        return ResponseEntity.ok(response);
    }

    /**
     * Confirm who a payment would go to. Any customer allowed to pay may ask; only a masked name is returned.
     */
    @PreAuthorize("hasAuthority('PAYMENT_CREATE_OWN')")
    @GetMapping("/{id}/payee")
    public ResponseEntity<com.securepay.user.model.PayeeView> getPayee(@PathVariable Long id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("No customer found with that ID"));
        return ResponseEntity.ok(new com.securepay.user.model.PayeeView(user.getId(),
                com.securepay.user.model.PayeeView.mask(user.getName())));
    }

    /**
     * Get payment history for a user
     */
    @PreAuthorize("hasAuthority('PAYMENT_READ_ANY') or (hasAuthority('PAYMENT_READ_OWN') and @ownership.owns(authentication, #id))")
    @GetMapping("/{id}/history")
    public ResponseEntity<String> getPaymentHistory(@PathVariable Long id) {
        userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + id));
        return ResponseEntity.ok(paymentClient.history(id));
    }
}
