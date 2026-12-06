package com.securepay.user.service;

import com.securepay.user.exception.ConflictException;
import com.securepay.user.exception.ServiceUnavailableException;
import com.securepay.user.exception.ValidationException;
import com.securepay.user.model.CreateUserRequest;
import com.securepay.user.model.User;
import com.securepay.user.repository.UserRepository;
import com.securepay.user.service.LedgerClient.LedgerAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class BalanceServiceTest {

    private LedgerClient ledger;
    private UserRepository users;
    private BalanceService service;

    @BeforeEach
    void setUp() {
        ledger = mock(LedgerClient.class);
        users = mock(UserRepository.class);
        service = new BalanceService(ledger, users);
        when(ledger.openAccount(eq(LedgerClient.SYSTEM_EXTERNAL), eq(true))).thenReturn(new LedgerAccount(1L, new BigDecimal("-500")));
        when(ledger.openAccount(eq("USER:5"), eq(false))).thenReturn(new LedgerAccount(55L, new BigDecimal("100.50")));
        when(users.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", 5L);
            return u;
        });
    }

    @Test
    void depositIsOneBalancedTransferWithDeterministicReference() {
        service.performDeposit(5L, new BigDecimal("25.10"), "test", "KEY-1");

        verify(ledger, times(1)).transfer(eq("DEPOSIT:KEY-1"), eq("DEPOSIT"), eq("test"),
                eq(1L), eq(55L), eq(new BigDecimal("25.10")));
    }

    @Test
    void depositWithoutKeyGetsAUniqueReferenceEachTime() {
        service.performDeposit(5L, BigDecimal.TEN, "a", null);
        service.performDeposit(5L, BigDecimal.TEN, "b", " ");

        ArgumentCaptor<String> refs = ArgumentCaptor.forClass(String.class);
        verify(ledger, times(2)).transfer(refs.capture(), anyString(), anyString(), any(), any(), any());
        assertThat(refs.getAllValues()).doesNotHaveDuplicates().allMatch(r -> r.startsWith("DEPOSIT:"));
    }

    @Test
    void invalidIdempotencyKeyAndAmountAreRejectedBeforeAnyLedgerCall() {
        assertThatThrownBy(() -> service.performDeposit(5L, BigDecimal.TEN, "x", "bad key!")).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.performDeposit(5L, BigDecimal.ZERO, "x", "K")).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.performDeposit(5L, new BigDecimal("-1"), "x", "K")).isInstanceOf(ValidationException.class);
        verifyNoInteractions(ledger);
    }

    @Test
    void ledgerOutageIsAnErrorNotAZeroBalance() {
        when(ledger.openAccount(eq("USER:5"), eq(false))).thenThrow(new ServiceUnavailableException("down"));

        assertThatThrownBy(() -> service.calculateBalance(5L)).isInstanceOf(ServiceUnavailableException.class);
        assertThat(service.balanceOrNull(5L)).isNull();
    }

    @Test
    void balanceIsReadFromTheLedgerExactly() {
        assertThat(service.calculateBalance(5L)).isEqualByComparingTo("100.50");
    }

    @Test
    void failedInitialDepositKeepsTheUserAndNamesItInTheError() {
        doThrow(new ServiceUnavailableException("ledger down")).when(ledger)
                .transfer(anyString(), anyString(), anyString(), any(), any(), any());

        CreateUserRequest request = new CreateUserRequest("Asha", "asha@example.com", "9999999999", new BigDecimal("50"));

        assertThatThrownBy(() -> service.createUser(request))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessageContaining("User 5 was created").hasMessageContaining("INITIAL-5");
        verify(users, never()).delete(any());
    }

    @Test
    void initialDepositUsesTheDeterministicInitialReference() {
        service.createUser(new CreateUserRequest("Asha", "asha@example.com", "9999999999", new BigDecimal("50")));

        verify(ledger).transfer(eq("DEPOSIT:INITIAL-5"), eq("DEPOSIT"), anyString(), eq(1L), eq(55L), eq(new BigDecimal("50")));
    }

    @Test
    void ledgerErrorsAreTranslatedByKind() {
        HttpClientErrorException conflict = HttpClientErrorException.create(HttpStatus.CONFLICT, "Conflict",
                new HttpHeaders(), "mismatch".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        HttpClientErrorException rejected = HttpClientErrorException.create(HttpStatus.UNPROCESSABLE_ENTITY, "x",
                new HttpHeaders(), "INSUFFICIENT_FUNDS".getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        assertThat(LedgerClient.translate(conflict)).isInstanceOf(ConflictException.class);
        assertThat(LedgerClient.translate(rejected)).isInstanceOf(ValidationException.class).hasMessageContaining("422");
        assertThat(LedgerClient.translate(new ResourceAccessException("timeout"))).isInstanceOf(ServiceUnavailableException.class);
    }

    @Test
    void statementReadsTheLedgerForTheCustomersOwnAccountAndCapsTheSize() {
        var line = new LedgerClient.StatementLine(1L, 2L, "DEPOSIT:FUNDING-9", "DEPOSIT", "Approved funding #9", "CREDIT", new BigDecimal("250.00"), java.time.Instant.now());
        when(ledger.statement(55L, 100)).thenReturn(java.util.List.of(line));
        assertThat(service.statement(5L, 100000)).containsExactly(line);
        verify(ledger).statement(55L, 100);
        assertThatThrownBy(() -> service.statement(0L, 10)).isInstanceOf(ValidationException.class);
    }
}
