package com.securepay.payment.security;

import com.securepay.payment.config.Ownership;
import com.securepay.payment.config.SecurityConfig;
import com.securepay.payment.controller.PaymentController;
import com.securepay.payment.model.PaymentResponse;
import com.securepay.payment.model.PaymentView;
import com.securepay.payment.service.TransactionSagaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Every endpoint enforces its permission and customer ownership on the server, independent of any UI. */
@WebMvcTest(PaymentController.class)
@Import({SecurityConfig.class, Ownership.class})
class PaymentSecurityTest {

    @Autowired MockMvc mvc;
    @MockBean TransactionSagaService saga;
    @MockBean com.securepay.payment.service.ApprovalService approvals;

    private static final String PAY = "{\"fromUserId\":1,\"toUserId\":2,\"amount\":10.00}";

    private static RequestPostProcessor token(Long cid, String... permissions) {
        return jwt().jwt(j -> {
            if (cid != null) j.claim("cid", cid);
        }).authorities(Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new));
    }

    @BeforeEach
    void stubs() {
        PaymentResponse ok = new PaymentResponse(1L, "COMPLETED", "ok");
        ok.setCorrelationId("k1");
        when(saga.processPayment(any(), any())).thenReturn(ok);
        when(saga.getHistory(any())).thenReturn("");
        when(saga.getHistoryEntries(any())).thenReturn(java.util.List.of());
        when(saga.requestReversal(any(), anyString())).thenReturn(new PaymentView(5L, 1L, 2L, BigDecimal.TEN,
                "REVERSED", "c", null, "x", 0, null, null, Instant.now(), Instant.now()));
        when(saga.retryManualReview(any(), any())).thenReturn(new PaymentView(5L, 1L, 2L, BigDecimal.TEN,
                "COMPLETED", "c", null, null, 0, null, null, Instant.now(), Instant.now()));
    }

    private org.springframework.test.web.servlet.ResultActions pay(RequestPostProcessor auth) throws Exception {
        return mvc.perform(post("/payments").with(auth).contentType(MediaType.APPLICATION_JSON).content(PAY));
    }

    @Test
    void anonymousRequestsAreRejected() throws Exception {
        mvc.perform(post("/payments").contentType(MediaType.APPLICATION_JSON).content(PAY)).andExpect(status().isUnauthorized());
        mvc.perform(get("/payments/5")).andExpect(status().isUnauthorized());
    }

    @Test
    void customerCanPayOnlyFromOwnProfile() throws Exception {
        pay(token(1L, "PAYMENT_CREATE_OWN")).andExpect(status().isOk());
        verify(saga).processPayment(any(), any());

        clearInvocations(saga);
        pay(token(2L, "PAYMENT_CREATE_OWN")).andExpect(status().isForbidden());
        verifyNoInteractions(saga);
    }

    @Test
    void missingPermissionOrUnlinkedProfileIsForbidden() throws Exception {
        pay(token(1L, "PAYMENT_READ_OWN")).andExpect(status().isForbidden());
        pay(token(null, "PAYMENT_CREATE_OWN")).andExpect(status().isForbidden());
        pay(token(1L)).andExpect(status().isForbidden()); // e.g. password change still pending: no authorities
        verifyNoInteractions(saga);
    }

    @Test
    void reversalIsMakerCheckerWithSeparatePermissions() throws Exception {
        var request = new com.securepay.payment.model.ApprovalRequest("PAYMENT_REVERSAL", 5L, "x", "7", "maker", Instant.now().plusSeconds(60));
        when(approvals.requestReversal(any(), anyString(), anyString(), anyString())).thenReturn(request);
        when(approvals.approve(any(), anyString(), anyString(), any())).thenReturn(request);
        when(approvals.reject(any(), anyString(), anyString(), anyString())).thenReturn(request);
        String body = "{\"reason\":\"x\"}";

        // maker: may file a request, may NOT approve
        mvc.perform(post("/payments/5/reverse").with(token(1L, "PAYMENT_CREATE_OWN")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/payments/5/reverse").with(token(null, "PAYMENT_REVERSE_REQUEST")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted());
        mvc.perform(post("/payments/approvals/3/approve").with(token(null, "PAYMENT_REVERSE_REQUEST")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());

        // checker: may decide, may NOT file requests; no direct reversal path exists any more
        mvc.perform(post("/payments/approvals/3/approve").with(token(null, "PAYMENT_REVERSE_APPROVE")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        mvc.perform(post("/payments/approvals/3/reject").with(token(null, "PAYMENT_REVERSE_APPROVE")).contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"no\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/payments/5/reverse").with(token(null, "PAYMENT_REVERSE_APPROVE")).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        verify(saga, never()).requestReversal(any(), anyString());
    }

    @Test
    void approvalQueueIsVisibleOnlyToMakersAndCheckers() throws Exception {
        when(approvals.list(any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(java.util.List.of());
        mvc.perform(get("/payments/approvals").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/payments/approvals").with(token(null, "PAYMENT_REVERSE_APPROVE"))).andExpect(status().isOk());
        mvc.perform(get("/payments/approvals").with(token(null, "PAYMENT_REVERSE_REQUEST"))).andExpect(status().isOk());
    }

    @Test
    void manualRetryNeedsItsOwnPermission() throws Exception {
        mvc.perform(post("/payments/5/manual-review/retry").with(token(null, "PAYMENT_REVERSE_REQUEST"))).andExpect(status().isForbidden());
        mvc.perform(post("/payments/5/manual-review/retry").with(token(null, "SAGA_MANUAL_RETRY"))).andExpect(status().isOk());
    }

    @Test
    void structuredHistoryIsOwnOnly() throws Exception {
        mvc.perform(get("/payments/user/1").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isOk());
        mvc.perform(get("/payments/user/2").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/payments/user/1").with(token(1L))).andExpect(status().isForbidden());
        mvc.perform(get("/payments/user/1")).andExpect(status().isUnauthorized());
    }

    @Test
    void historyIsOwnOrPrivileged() throws Exception {
        mvc.perform(get("/payments/history/1").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isOk());
        mvc.perform(get("/payments/history/2").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/payments/history/2").with(token(null, "PAYMENT_READ_ANY"))).andExpect(status().isOk());
    }

    @Test
    void paymentDetailsAreOperatorOnly() throws Exception {
        mvc.perform(get("/payments/5").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/payments/5/events").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isForbidden());
    }
}
