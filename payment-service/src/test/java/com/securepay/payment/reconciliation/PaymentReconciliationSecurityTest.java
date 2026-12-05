package com.securepay.payment.reconciliation;

import com.securepay.payment.config.Ownership;
import com.securepay.payment.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PaymentReconciliationController.class)
@Import({SecurityConfig.class, Ownership.class})
class PaymentReconciliationSecurityTest {

    @Autowired MockMvc mvc;
    @MockBean PaymentReconciliationService service;

    private static RequestPostProcessor token(String... permissions) {
        return jwt().jwt(j -> j.subject("op-1"))
                .authorities(Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new));
    }

    private static PaymentReconciliationService.RunView sample() {
        return new PaymentReconciliationService.RunView(1L, Instant.now(), Instant.now(), "op-1", "OK", 24, 0, 0, 0, List.of());
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/payments/reconciliation/runs")).andExpect(status().isUnauthorized());
        mvc.perform(post("/payments/reconciliation/runs")).andExpect(status().isUnauthorized());
    }

    @Test
    void readerCannotStartARun() throws Exception {
        when(service.recentRuns(20)).thenReturn(List.of());
        mvc.perform(get("/payments/reconciliation/runs").with(token("RECONCILIATION_READ"))).andExpect(status().isOk());
        mvc.perform(post("/payments/reconciliation/runs").with(token("RECONCILIATION_READ"))).andExpect(status().isForbidden());
    }

    @Test
    void operatorRunIsAttributedAndConcurrentRunIsConflict() throws Exception {
        when(service.run(anyString())).thenReturn(sample());
        mvc.perform(post("/payments/reconciliation/runs").with(token("RECONCILIATION_RUN"))).andExpect(status().isOk());
        verify(service).run("op-1");

        when(service.run(anyString())).thenThrow(new PaymentReconciliationService.RunInProgressException());
        mvc.perform(post("/payments/reconciliation/runs").with(token("RECONCILIATION_RUN"))).andExpect(status().isConflict());
    }

    @Test
    void customerTokenCannotReachReconciliation() throws Exception {
        mvc.perform(get("/payments/reconciliation/runs").with(token("PAYMENT_CREATE_OWN"))).andExpect(status().isForbidden());
    }
}
