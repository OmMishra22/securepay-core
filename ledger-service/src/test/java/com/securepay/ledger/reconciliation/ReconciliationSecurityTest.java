package com.securepay.ledger.reconciliation;

import com.securepay.ledger.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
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

@WebMvcTest(ReconciliationController.class)
@Import(SecurityConfig.class)
@org.springframework.test.context.TestPropertySource(properties = {"LEDGER_USER=ledger-test", "LEDGER_PASSWORD=ledger-test-pw"})
class ReconciliationSecurityTest {

    @Autowired MockMvc mvc;
    @MockBean ReconciliationService service;

    private static RequestPostProcessor token(String... permissions) {
        return jwt().jwt(j -> j.subject("op-1"))
                .authorities(Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new));
    }

    private static ReconciliationService.RunView sample() {
        return new ReconciliationService.RunView(1L, Instant.now(), Instant.now(), "op-1", "OK", 0, 0, BigDecimal.ZERO, BigDecimal.ZERO, 0, List.of());
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/ledger/reconciliation/runs")).andExpect(status().isUnauthorized());
        mvc.perform(post("/ledger/reconciliation/runs")).andExpect(status().isUnauthorized());
    }

    @Test
    void readerCanReadButNotRun() throws Exception {
        when(service.recentRuns(20)).thenReturn(List.of());
        mvc.perform(get("/ledger/reconciliation/runs").with(token("RECONCILIATION_READ"))).andExpect(status().isOk());
        mvc.perform(post("/ledger/reconciliation/runs").with(token("RECONCILIATION_READ"))).andExpect(status().isForbidden());
    }

    @Test
    void operatorRunIsAttributedToTheCaller() throws Exception {
        when(service.run(anyString())).thenReturn(sample());
        mvc.perform(post("/ledger/reconciliation/runs").with(token("RECONCILIATION_RUN"))).andExpect(status().isOk());
        verify(service).run("op-1");
    }

    @Test
    void customerTokenCannotReachReconciliation() throws Exception {
        mvc.perform(get("/ledger/reconciliation/runs").with(token("PAYMENT_CREATE_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/ledger/reconciliation/runs/1").with(token("ACCOUNT_READ_OWN"))).andExpect(status().isForbidden());
    }
}
