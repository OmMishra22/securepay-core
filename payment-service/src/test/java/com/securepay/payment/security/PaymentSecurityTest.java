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
        when(saga.requestReversal(any(), anyString())).thenReturn(new PaymentView(5L, 1L, 2L, BigDecimal.TEN,
                "REVERSED", "c", null, "x", 0, null, null, Instant.now(), Instant.now()));
        when(saga.retryManualReview(any())).thenReturn(new PaymentView(5L, 1L, 2L, BigDecimal.TEN,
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
    void reversalAndManualRetryNeedOperatorPermissions() throws Exception {
        String body = "{\"reason\":\"x\"}";
        mvc.perform(post("/payments/5/reverse").with(token(1L, "PAYMENT_CREATE_OWN", "PAYMENT_READ_OWN"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/payments/5/reverse").with(token(null, "PAYMENT_REVERSE"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());

        mvc.perform(post("/payments/5/manual-review/retry").with(token(null, "PAYMENT_REVERSE"))).andExpect(status().isForbidden());
        mvc.perform(post("/payments/5/manual-review/retry").with(token(null, "SAGA_MANUAL_RETRY"))).andExpect(status().isOk());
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
