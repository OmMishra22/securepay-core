package com.securepay.user.security;

import com.securepay.user.config.Ownership;
import com.securepay.user.config.SecurityConfig;
import com.securepay.user.controller.FundingController;
import com.securepay.user.service.FundingService;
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

import java.util.Arrays;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Who may propose, decide and read funding requests; customers can do none of it. */
@WebMvcTest(FundingController.class)
@Import({SecurityConfig.class, Ownership.class})
class FundingSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean FundingService funding;

    private static RequestPostProcessor staff(String... permissions) {
        return jwt().jwt(j -> j.subject("u1").claim("username", "maya"))
                .authorities(Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new));
    }

    private static final String BODY = "{\"customerId\":5,\"amount\":250.00,\"reason\":\"advance\"}";

    @Test
    void anonymousAndCustomersCannotUseFunding() throws Exception {
        mvc.perform(get("/users/funding-requests")).andExpect(status().isUnauthorized());
        for (String[] perms : new String[][]{{"ACCOUNT_READ_OWN", "PAYMENT_CREATE_OWN", "PAYMENT_READ_OWN"}, {"DEPOSIT_OWN"}}) {
            mvc.perform(post("/users/funding-requests").with(staff(perms)).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
            mvc.perform(post("/users/funding-requests/1/approve").with(staff(perms))).andExpect(status().isForbidden());
            mvc.perform(get("/users/funding-requests").with(staff(perms))).andExpect(status().isForbidden());
        }
        verifyNoInteractions(funding);
    }

    @Test
    void aRequesterCanProposeButNotDecide() throws Exception {
        mvc.perform(post("/users/funding-requests").with(staff("FUNDING_REQUEST")).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isAccepted());
        mvc.perform(post("/users/funding-requests/1/approve").with(staff("FUNDING_REQUEST"))).andExpect(status().isForbidden());
        mvc.perform(post("/users/funding-requests/1/reject").with(staff("FUNDING_REQUEST")).contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"no\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/users/funding-requests/1/complete").with(staff("FUNDING_REQUEST"))).andExpect(status().isForbidden());
        verify(funding).request(eq(5L), any(), eq("advance"), eq("u1"), eq("maya"));
        verify(funding, never()).approve(any(), any(), any(), any());
    }

    @Test
    void anApproverCanDecideButNotPropose() throws Exception {
        mvc.perform(post("/users/funding-requests/1/approve").with(staff("FUNDING_APPROVE"))).andExpect(status().isOk());
        mvc.perform(post("/users/funding-requests/1/complete").with(staff("FUNDING_APPROVE"))).andExpect(status().isOk());
        mvc.perform(get("/users/funding-requests").with(staff("FUNDING_APPROVE"))).andExpect(status().isOk());
        mvc.perform(post("/users/funding-requests").with(staff("FUNDING_APPROVE")).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
        verify(funding).approve(1L, "u1", "maya", null);
    }

    @Test
    void invalidBodiesAreRejectedBeforeReachingTheService() throws Exception {
        for (String bad : new String[]{"{\"customerId\":5,\"amount\":0,\"reason\":\"x\"}", "{\"customerId\":5,\"amount\":1.234,\"reason\":\"x\"}", "{\"customerId\":5,\"amount\":5,\"reason\":\" \"}", "{\"amount\":5,\"reason\":\"x\"}"}) {
            mvc.perform(post("/users/funding-requests").with(staff("FUNDING_REQUEST")).contentType(MediaType.APPLICATION_JSON).content(bad)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(funding);
    }

    private static RequestPostProcessor customer(Object cid, String... permissions) {
        return jwt().jwt(j -> { j.subject("u5").claim("username", "asha"); if (cid != null) j.claim("cid", cid); })
                .authorities(Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new));
    }

    private static final String OWN_BODY = "{\"amount\":250.00,\"reason\":\"rent\",\"customerId\":999}";

    @Test
    void aCustomerFilesForTheirOwnAccountOnlyEvenIfTheBodyNamesAnotherCustomer() throws Exception {
        mvc.perform(post("/users/me/funding-requests").with(customer(5, "FUNDING_REQUEST_OWN")).contentType(MediaType.APPLICATION_JSON).content(OWN_BODY))
                .andExpect(status().isAccepted());
        verify(funding).requestOwn(eq(5L), eq("u5"), eq("asha"), any(), eq("rent"));
        mvc.perform(get("/users/me/funding-requests").with(customer(5, "FUNDING_REQUEST_OWN"))).andExpect(status().isOk());
        verify(funding).listOwn(eq(5L), anyInt());
    }

    @Test
    void ownFundingNeedsThePermissionAndABankingProfile() throws Exception {
        mvc.perform(post("/users/me/funding-requests").contentType(MediaType.APPLICATION_JSON).content(OWN_BODY)).andExpect(status().isUnauthorized());
        for (String perm : new String[]{"ACCOUNT_READ_OWN", "FUNDING_REQUEST", "FUNDING_APPROVE"}) {
            mvc.perform(post("/users/me/funding-requests").with(customer(5, perm)).contentType(MediaType.APPLICATION_JSON).content(OWN_BODY)).andExpect(status().isForbidden());
            mvc.perform(get("/users/me/funding-requests").with(customer(5, perm))).andExpect(status().isForbidden());
        }
        mvc.perform(post("/users/me/funding-requests").with(customer(null, "FUNDING_REQUEST_OWN")).contentType(MediaType.APPLICATION_JSON).content(OWN_BODY)).andExpect(status().isForbidden());
        verifyNoInteractions(funding);
    }

    @Test
    void aCustomerCannotUseTheStaffEndpoints() throws Exception {
        mvc.perform(post("/users/funding-requests").with(customer(5, "FUNDING_REQUEST_OWN")).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
        mvc.perform(post("/users/funding-requests/1/approve").with(customer(5, "FUNDING_REQUEST_OWN"))).andExpect(status().isForbidden());
        mvc.perform(get("/users/funding-requests").with(customer(5, "FUNDING_REQUEST_OWN"))).andExpect(status().isForbidden());
        verifyNoInteractions(funding);
    }
}
