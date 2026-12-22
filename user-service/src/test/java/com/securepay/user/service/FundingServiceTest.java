package com.securepay.user.service;

import com.securepay.user.exception.ConflictException;
import com.securepay.user.exception.ForbiddenOperationException;
import com.securepay.user.exception.ServiceUnavailableException;
import com.securepay.user.exception.ValidationException;
import com.securepay.user.model.FundingRequest;
import com.securepay.user.model.FundingStatus;
import com.securepay.user.model.FundingView;
import com.securepay.user.model.User;
import com.securepay.user.repository.FundingRequestRepository;
import com.securepay.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FundingServiceTest {
    private FundingRequestRepository requests;
    private UserRepository users;
    private BalanceService balances;
    private FundingService service;
    private AccountEvents events;

    @BeforeEach
    void setUp() {
        requests = mock(FundingRequestRepository.class);
        users = mock(UserRepository.class);
        balances = mock(BalanceService.class);
        events = mock(AccountEvents.class);
        service = new FundingService(requests, users, balances, new BigDecimal("1000.00"), 24, new BigDecimal("500.00"), 2, events,
                new org.springframework.transaction.support.TransactionTemplate(mock(org.springframework.transaction.PlatformTransactionManager.class)));
        when(users.findById(5L)).thenReturn(Optional.of(new User("Asha", "a@x.io", "1")));
        when(requests.save(any())).thenAnswer(i -> withId(i.getArgument(0), 9L));
    }

    private static FundingRequest withId(FundingRequest f, long id) {
        ReflectionTestUtils.setField(f, "id", id);
        return f;
    }

    private FundingRequest stored(FundingStatus status, String makerId) {
        FundingRequest f = withId(new FundingRequest(5L, new BigDecimal("250.00"), "salary advance", makerId, "maya", Instant.now().plusSeconds(3600)), 9L);
        ReflectionTestUtils.setField(f, "status", status);
        when(requests.findById(9L)).thenReturn(Optional.of(f));
        return f;
    }

    @Test
    void requestingCreatesAPendingRequestAndMovesNoMoney() {
        FundingView v = service.request(5L, new BigDecimal("250.00"), " salary advance ", "u1", "maya");
        assertEquals("PENDING", v.status());
        assertEquals("Asha", v.customerName());
        verifyNoInteractions(balances);
    }

    @Test
    void invalidRequestsAreRefused() {
        assertThrows(ValidationException.class, () -> service.request(5L, new BigDecimal("0"), "r", "u1", "m"));
        assertThrows(ValidationException.class, () -> service.request(5L, new BigDecimal("1.234"), "r", "u1", "m"));
        assertThrows(ValidationException.class, () -> service.request(5L, new BigDecimal("1000.01"), "r", "u1", "m"));
        assertThrows(ValidationException.class, () -> service.request(5L, BigDecimal.TEN, " ", "u1", "m"));
        assertThrows(RuntimeException.class, () -> service.request(77L, BigDecimal.TEN, "r", "u1", "m"));
        verify(requests, never()).save(any());
    }

    @Test
    void approvalCreditsExactlyOnceUsingTheFundingReference() {
        when(requests.decide(eq(9L), eq(FundingStatus.APPROVED), eq("u2"), eq("fatima"), any(), any(Instant.class))).thenReturn(1);
        stored(FundingStatus.APPROVED, "u1");
        service.approve(9L, "u2", "fatima", "ok");
        verify(balances).performDeposit(eq(5L), eq(new BigDecimal("250.00")), contains("Approved funding #9"), eq("FUNDING-9"));
        verify(requests).markPosted(eq(9L), any(Instant.class));
    }

    @Test
    void theMakerCannotApproveTheirOwnRequestAndNothingIsPosted() {
        when(requests.decide(anyLong(), any(), any(), any(), any(), any())).thenReturn(0);
        stored(FundingStatus.PENDING, "u1");
        assertThrows(ForbiddenOperationException.class, () -> service.approve(9L, "u1", "maya", null));
        verifyNoInteractions(balances);
    }

    @Test
    void anAlreadyDecidedRequestCannotBeDecidedAgain() {
        when(requests.decide(anyLong(), any(), any(), any(), any(), any())).thenReturn(0);
        stored(FundingStatus.POSTED, "u1");
        assertThrows(ConflictException.class, () -> service.approve(9L, "u2", "fatima", null));
        verifyNoInteractions(balances);
    }

    @Test
    void anUnconfirmedCreditStaysApprovedAndIsNeverMarkedPostedOrFailed() {
        when(requests.decide(anyLong(), any(), any(), any(), any(), any())).thenReturn(1);
        stored(FundingStatus.APPROVED, "u1");
        doThrow(new RuntimeException("timeout")).when(balances).performDeposit(any(), any(), any(), any());
        assertThrows(ServiceUnavailableException.class, () -> service.approve(9L, "u2", "fatima", null));
        verify(requests, never()).markPosted(anyLong(), any());
    }

    @Test
    void completeRetriesWithTheSameReferenceAndIsIdempotentOnceDone() {
        stored(FundingStatus.APPROVED, "u1");
        service.complete(9L);
        service.complete(9L);
        verify(balances, times(2)).performDeposit(eq(5L), any(), any(), eq("FUNDING-9")); // same key: ledger credits once
        stored(FundingStatus.POSTED, "u1");
        clearInvocations(balances);
        service.complete(9L);
        verifyNoInteractions(balances);
    }

    @Test
    void aPendingRequestCannotBeCompletedAndRejectionNeedsANote() {
        stored(FundingStatus.PENDING, "u1");
        assertThrows(ConflictException.class, () -> service.complete(9L));
        assertThrows(ValidationException.class, () -> service.reject(9L, "u2", "fatima", " "));
    }

    @Test
    void aCustomerRequestIsPendingMovesNoMoneyAndIsFiledForTheirOwnAccount() {
        when(requests.countByCustomerIdAndStatus(5L, FundingStatus.PENDING)).thenReturn(0L);
        var v = service.requestOwn(5L, "u5", "asha", new BigDecimal("250.00"), " rent ");
        assertEquals("PENDING", v.status());
        verify(requests).save(argThat(f -> f.getCustomerId().equals(5L) && f.getMakerId().equals("u5")));
        verifyNoInteractions(balances);
    }

    @Test
    void customerLimitsAreEnforcedBeforeAnythingIsSaved() {
        when(requests.countByCustomerIdAndStatus(5L, FundingStatus.PENDING)).thenReturn(2L);
        assertThrows(ValidationException.class, () -> service.requestOwn(5L, "u5", "asha", new BigDecimal("500.01"), "r"));
        assertThrows(ConflictException.class, () -> service.requestOwn(5L, "u5", "asha", BigDecimal.TEN, "r"));
        when(requests.countByCustomerIdAndStatus(5L, FundingStatus.PENDING)).thenReturn(0L);
        assertThrows(ValidationException.class, () -> service.requestOwn(5L, "u5", "asha", null, "r"));
        verify(requests, never()).save(any());
    }

    @Test
    void aCustomerOnlyEverListsTheirOwnRequests() {
        FundingRequest own = stored(FundingStatus.PENDING, "u5");
        when(requests.findByCustomerIdOrderByIdDesc(eq(5L), any())).thenReturn(List.of(own));
        var rows = service.listOwn(5L, 20);
        assertEquals(1, rows.size());
        verify(requests, never()).findAllByOrderByIdDesc(any());
    }

    @Test
    void creditedIsRecordedOnlyByTheCallThatWinsTheUpdate() {
        stored(FundingStatus.APPROVED, "u1");
        when(requests.markPosted(eq(9L), any(Instant.class))).thenReturn(1, 0);
        service.complete(9L);
        service.complete(9L); // a retry that loses the update must not emit a second event
        verify(events, times(1)).recordFunding(eq("FUNDING_CREDITED"), eq(9L), eq(5L), any(), isNull());
    }

    @Test
    void aRejectionRecordsItsEventAndALostDecisionRecordsNone() {
        when(requests.decide(eq(9L), eq(FundingStatus.REJECTED), any(), any(), any(), any(Instant.class))).thenReturn(1);
        stored(FundingStatus.REJECTED, "u1");
        service.reject(9L, "u2", "fatima", " not allowed ");
        verify(events).recordFunding("FUNDING_REJECTED", 9L, 5L, new BigDecimal("250.00"), "not allowed");
        clearInvocations(events);
        when(requests.decide(anyLong(), any(), any(), any(), any(), any())).thenReturn(0);
        stored(FundingStatus.POSTED, "u1");
        assertThrows(ConflictException.class, () -> service.reject(9L, "u2", "fatima", "x"));
        verifyNoInteractions(events);
    }

    @Test
    void aCustomerRequestRecordsItsEventInTheSameStep() {
        when(requests.countByCustomerIdAndStatus(5L, FundingStatus.PENDING)).thenReturn(0L);
        service.requestOwn(5L, "u5", "asha", new BigDecimal("250.00"), "rent");
        verify(events).recordFunding("FUNDING_REQUESTED", 9L, 5L, new BigDecimal("250.00"), null, "u5");
    }
}
