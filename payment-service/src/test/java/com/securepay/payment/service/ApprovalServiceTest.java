package com.securepay.payment.service;

import com.securepay.payment.exception.ForbiddenOperationException;
import com.securepay.payment.exception.InvalidStateException;
import com.securepay.payment.exception.ValidationException;
import com.securepay.payment.model.ApprovalRequest;
import com.securepay.payment.model.ApprovalStatus;
import com.securepay.payment.model.Transaction;
import com.securepay.payment.model.TransactionState;
import com.securepay.payment.repository.ApprovalRequestRepository;
import com.securepay.payment.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.env.MockEnvironment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ApprovalServiceTest {
    ApprovalRequestRepository approvals;
    TransactionRepository transactions;
    TransactionSagaService saga;
    ApprovalService service;

    @BeforeEach
    void setUp() {
        approvals = mock(ApprovalRequestRepository.class);
        transactions = mock(TransactionRepository.class);
        saga = mock(TransactionSagaService.class);
        service = new ApprovalService(approvals, transactions, saga, new MockEnvironment());
        Transaction completed = new Transaction(1L, 2L, new BigDecimal("10"), "k");
        completed.setId(5L);
        completed.setState(TransactionState.COMPLETED);
        when(transactions.findById(5L)).thenReturn(Optional.of(completed));
        when(approvals.saveAndFlush(any(ApprovalRequest.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private ApprovalRequest pending(String maker) {
        return new ApprovalRequest("PAYMENT_REVERSAL", 5L, "dispute", maker, "m-" + maker, Instant.now().plusSeconds(3600));
    }

    @Test
    void requestCreatesAPendingRequestAndMovesNoMoney() {
        ApprovalRequest r = service.requestReversal(5L, "dispute", "7", "maker");
        assertThat(r.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(r.getMakerId()).isEqualTo("7");
        verifyNoInteractions(saga);
    }

    @Test
    void onlyCompletedPaymentsAndNonBlankReasonsAreAccepted() {
        Transaction failed = new Transaction(1L, 2L, BigDecimal.ONE, "k2");
        failed.setState(TransactionState.FAILED);
        when(transactions.findById(6L)).thenReturn(Optional.of(failed));
        assertThatThrownBy(() -> service.requestReversal(6L, "x", "7", "m")).isInstanceOf(InvalidStateException.class);
        assertThatThrownBy(() -> service.requestReversal(5L, "  ", "7", "m")).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.requestReversal(99L, "x", "7", "m")).hasMessageContaining("not found");
    }

    @Test
    void secondPendingRequestForTheSamePaymentIsRefused() {
        when(approvals.saveAndFlush(any(ApprovalRequest.class))).thenThrow(new DataIntegrityViolationException("dup"));
        assertThatThrownBy(() -> service.requestReversal(5L, "x", "7", "m"))
                .isInstanceOf(InvalidStateException.class).hasMessageContaining("already pending");
    }

    @Test
    void approvalByAnotherPersonExecutesTheReversalOnce() {
        ApprovalRequest r = pending("7");
        when(approvals.decide(eq(3L), eq(ApprovalStatus.APPROVED), eq("8"), anyString(), any(), any())).thenReturn(1);
        when(approvals.findById(3L)).thenReturn(Optional.of(r));

        service.approve(3L, "8", "checker", "ok");

        verify(saga, times(1)).requestReversal(eq(5L), anyString());
    }

    @Test
    void makerCannotApproveOwnRequest() {
        when(approvals.decide(any(), any(), any(), any(), any(), any())).thenReturn(0);
        when(approvals.findById(3L)).thenReturn(Optional.of(pending("7")));

        assertThatThrownBy(() -> service.approve(3L, "7", "maker", null))
                .isInstanceOf(ForbiddenOperationException.class).hasMessageContaining("maker");
        verifyNoInteractions(saga);
    }

    @Test
    void alreadyDecidedOrExpiredRequestsNeverExecute() {
        ApprovalRequest decided = pending("7");
        when(approvals.decide(any(), any(), any(), any(), any(), any())).thenReturn(0);
        when(approvals.findById(3L)).thenReturn(Optional.of(decided));
        // pending + different checker + lost update = expired
        assertThatThrownBy(() -> service.approve(3L, "8", "c", null)).isInstanceOf(InvalidStateException.class).hasMessageContaining("expired");
        verifyNoInteractions(saga);
    }

    @Test
    void rejectNeedsANoteAndNeverExecutes() {
        assertThatThrownBy(() -> service.reject(3L, "8", "c", " ")).isInstanceOf(ValidationException.class);
        when(approvals.decide(eq(3L), eq(ApprovalStatus.REJECTED), eq("8"), anyString(), anyString(), any())).thenReturn(1);
        when(approvals.findById(3L)).thenReturn(Optional.of(pending("7")));
        service.reject(3L, "8", "c", "not valid");
        verifyNoInteractions(saga);
    }

    @Test
    void failureToStartTheReversalIsRecordedNotHidden() {
        when(approvals.decide(any(), eq(ApprovalStatus.APPROVED), any(), any(), any(), any())).thenReturn(1);
        when(approvals.findById(3L)).thenReturn(Optional.of(pending("7")));
        doThrow(new InvalidStateException("payment moved on")).when(saga).requestReversal(any(), anyString());

        assertThatThrownBy(() -> service.approve(3L, "8", "c", null)).isInstanceOf(InvalidStateException.class);
        verify(approvals).markOutcome(eq(3L), eq(ApprovalStatus.EXECUTION_FAILED), contains("payment moved on"), any());
    }
}
