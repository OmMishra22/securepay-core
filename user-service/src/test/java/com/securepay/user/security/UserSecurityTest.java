package com.securepay.user.security;

import com.securepay.user.config.Ownership;
import com.securepay.user.config.SecurityConfig;
import com.securepay.user.controller.UserController;
import com.securepay.user.model.User;
import com.securepay.user.repository.UserRepository;
import com.securepay.user.service.BalanceService;
import com.securepay.user.service.PaymentClient;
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
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Customer data isolation and permission checks, enforced server-side. */
@WebMvcTest(UserController.class)
@Import({SecurityConfig.class, Ownership.class})
class UserSecurityTest {

    @Autowired MockMvc mvc;
    @MockBean UserRepository users;
    @MockBean PaymentClient paymentClient;
    @MockBean BalanceService balances;

    private static RequestPostProcessor token(Long cid, String... permissions) {
        return jwt().jwt(j -> {
            if (cid != null) j.claim("cid", cid);
        }).authorities(Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new));
    }

    @BeforeEach
    void stubs() {
        when(users.findById(any())).thenReturn(Optional.of(new User("Ann", "ann@example.com", "123456")));
        when(users.findAll()).thenReturn(List.of());
        when(balances.calculateBalance(any())).thenReturn(BigDecimal.TEN);
        when(balances.balanceOrNull(any())).thenReturn(BigDecimal.TEN);
        when(balances.getSystemAccountBalance()).thenReturn(BigDecimal.ZERO);
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/users/1/balance")).andExpect(status().isUnauthorized());
        mvc.perform(get("/users")).andExpect(status().isUnauthorized());
    }

    @Test
    void customerReadsOnlyOwnBalanceAndNeverTouchesOthersData() throws Exception {
        mvc.perform(get("/users/1/balance").with(token(1L, "ACCOUNT_READ_OWN"))).andExpect(status().isOk());

        clearInvocations(users, balances);
        mvc.perform(get("/users/2/balance").with(token(1L, "ACCOUNT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/users/2").with(token(1L, "ACCOUNT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/users/2/history").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isForbidden());
        verifyNoInteractions(users, balances, paymentClient); // denied before any lookup: no existence leak
    }

    @Test
    void customersCannotFundThemselvesAndPaymentsRequireOwnership() throws Exception {
        String deposit = "{\"amount\":100,\"description\":\"x\"}";
        // A customer can never credit their own account, even with a stale token that still carries the old permission.
        mvc.perform(post("/users/1/deposit").with(token(1L, "DEPOSIT_OWN")).contentType(MediaType.APPLICATION_JSON).content(deposit))
                .andExpect(status().isForbidden());
        mvc.perform(post("/users/1/deposit").with(token(1L, "ACCOUNT_READ_OWN", "PAYMENT_CREATE_OWN")).contentType(MediaType.APPLICATION_JSON).content(deposit))
                .andExpect(status().isForbidden());
        verifyNoInteractions(balances);

        String pay = "{\"toUserId\":2,\"amount\":5}";
        mvc.perform(post("/users/2/payments").with(token(1L, "PAYMENT_CREATE_OWN")).contentType(MediaType.APPLICATION_JSON).content(pay))
                .andExpect(status().isForbidden());
        verifyNoInteractions(paymentClient);
    }

    @Test
    void payeeLookupShowsOnlyAMaskedNameToCustomersWhoCanPay() throws Exception {
        when(users.findById(7L)).thenReturn(Optional.of(new User("Asha Menon", "asha@example.com", "9999999999")));
        mvc.perform(get("/users/7/payee").with(token(1L, "PAYMENT_CREATE_OWN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Asha M."))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.phone").doesNotExist());
        mvc.perform(get("/users/7/payee").with(token(1L, "ACCOUNT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/users/7/payee")).andExpect(status().isUnauthorized());
    }

    @Test
    void payeeLookupForUnknownIdIsNotFound() throws Exception {
        when(users.findById(99L)).thenReturn(Optional.empty());
        mvc.perform(get("/users/99/payee").with(token(1L, "PAYMENT_CREATE_OWN"))).andExpect(status().isNotFound());
    }

    @Test
    void senderNeverSeesTheRecipientsBalance() throws Exception {
        var reply = new com.securepay.user.model.UserPaymentResponse(5L, "COMPLETED", "ok", BigDecimal.TEN, new BigDecimal("12345.00"));
        when(paymentClient.initiate(any())).thenReturn(reply);
        mvc.perform(post("/users/1/payments").with(token(1L, "PAYMENT_CREATE_OWN")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"toUserId\":2,\"amount\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fromUserBalance").value(10))
                .andExpect(jsonPath("$.toUserBalance").doesNotExist());
    }

    @Test
    void userDirectoryAndCreationAreAdministrative() throws Exception {
        mvc.perform(get("/users").with(token(1L, "ACCOUNT_READ_OWN", "PAYMENT_CREATE_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/users").with(token(null, "USER_READ"))).andExpect(status().isOk());
        String create = "{\"name\":\"Bob\",\"email\":\"bob@example.com\",\"phone\":\"123456\"}";
        mvc.perform(post("/users").with(token(1L, "ACCOUNT_READ_OWN")).contentType(MediaType.APPLICATION_JSON).content(create))
                .andExpect(status().isForbidden());
    }

    @Test
    void systemBalanceIsOperatorOnly() throws Exception {
        mvc.perform(get("/users/system/balance").with(token(1L, "ACCOUNT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/users/system/balance").with(token(null, "LEDGER_READ_ANY"))).andExpect(status().isOk());
    }

    @Test
    void operatorsMayReadAnyBalanceAndHistory() throws Exception {
        mvc.perform(get("/users/2/balance").with(token(null, "LEDGER_READ_ANY"))).andExpect(status().isOk());
    }

    @Test
    void statementIsOwnOnlyUnlessStaffMayReadLedgers() throws Exception {
        when(balances.statement(any(), anyInt())).thenReturn(List.of());
        mvc.perform(get("/users/1/statement")).andExpect(status().isUnauthorized());
        mvc.perform(get("/users/1/statement").with(token(1L, "ACCOUNT_READ_OWN"))).andExpect(status().isOk());
        mvc.perform(get("/users/2/statement").with(token(1L, "ACCOUNT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/users/1/statement").with(token(1L, "PAYMENT_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/users/2/statement").with(token(null, "LEDGER_READ_ANY"))).andExpect(status().isOk());
    }
}
