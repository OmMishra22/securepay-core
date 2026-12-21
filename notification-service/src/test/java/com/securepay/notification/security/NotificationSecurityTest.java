package com.securepay.notification.security;

import com.securepay.notification.config.Ownership;
import com.securepay.notification.config.SecurityConfig;
import com.securepay.notification.controller.NotificationController;
import com.securepay.notification.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Arrays;
import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Notifications are readable only by their owner; the old unauthenticated-by-secret write endpoint is gone. */
@WebMvcTest(NotificationController.class)
@Import({SecurityConfig.class, Ownership.class})
class NotificationSecurityTest {

    @Autowired MockMvc mvc;
    @MockBean NotificationService service;

    private static RequestPostProcessor token(Long cid, String... permissions) {
        return jwt().jwt(j -> {
            if (cid != null) j.claim("cid", cid);
        }).authorities(Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new));
    }

    @Test
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/notifications/1")).andExpect(status().isUnauthorized());
    }

    @Test
    void ownerCanReadOwnNotifications() throws Exception {
        when(service.getNotifications(1L)).thenReturn(List.of());
        mvc.perform(get("/notifications/1").with(token(1L, "NOTIFICATION_READ_OWN"))).andExpect(status().isOk());
    }

    @Test
    void customerCannotReadSomeoneElsesNotifications() throws Exception {
        mvc.perform(get("/notifications/2").with(token(1L, "NOTIFICATION_READ_OWN"))).andExpect(status().isForbidden());
    }

    @Test
    void tokenWithoutPermissionIsForbidden() throws Exception {
        mvc.perform(get("/notifications/1").with(token(1L))).andExpect(status().isForbidden());
    }

    @Test
    void writeEndpointNoLongerExists() throws Exception {
        mvc.perform(post("/notifications").with(token(1L, "NOTIFICATION_READ_OWN")).contentType("application/json").content("{}"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void unreadCountAndReadMarkingAreOwnerOnly() throws Exception {
        when(service.unreadCount(1L)).thenReturn(3L);
        mvc.perform(get("/notifications/1/unread-count")).andExpect(status().isUnauthorized());
        mvc.perform(post("/notifications/1/read-all")).andExpect(status().isUnauthorized());
        for (String path : new String[]{"/notifications/2/unread-count"}) {
            mvc.perform(get(path).with(token(1L, "NOTIFICATION_READ_OWN"))).andExpect(status().isForbidden());
        }
        mvc.perform(post("/notifications/2/read-all").with(token(1L, "NOTIFICATION_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(post("/notifications/2/9/read").with(token(1L, "NOTIFICATION_READ_OWN"))).andExpect(status().isForbidden());
        mvc.perform(post("/notifications/1/read-all").with(token(1L))).andExpect(status().isForbidden());
        org.mockito.Mockito.verify(service, org.mockito.Mockito.never()).markAllRead(2L);
        org.mockito.Mockito.verify(service, org.mockito.Mockito.never()).markRead(org.mockito.ArgumentMatchers.eq(2L), org.mockito.ArgumentMatchers.anyLong());

        mvc.perform(get("/notifications/1/unread-count").with(token(1L, "NOTIFICATION_READ_OWN")))
                .andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.count").value(3));
        when(service.markAllRead(1L)).thenReturn(3);
        mvc.perform(post("/notifications/1/read-all").with(token(1L, "NOTIFICATION_READ_OWN")))
                .andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.marked").value(3));
        mvc.perform(post("/notifications/1/9/read").with(token(1L, "NOTIFICATION_READ_OWN"))).andExpect(status().isOk());
        org.mockito.Mockito.verify(service).markRead(1L, 9L);
    }
}
