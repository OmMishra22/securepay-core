package com.securepay.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.auth.repository.AuthUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import com.securepay.auth.service.UserProfileClient;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Real MySQL + full Spring Security chain: authentication, rotation, lockout, RBAC and guards. */
@Testcontainers
@SpringBootTest(properties = {
        "auth.bootstrap.admin-username=root-admin",
        "auth.bootstrap.admin-password=Bootstrap-Passw0rd-X",
        "auth.max-failed-attempts=3",
        "outbox.enabled=false"})
@AutoConfigureMockMvc
class AuthFlowIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withCommand("mysqld", "--log-bin-trust-function-creators=1");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }

    @MockBean UserProfileClient profiles;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthUserRepository users;

    private static final java.util.concurrent.atomic.AtomicLong NEXT_CID = new java.util.concurrent.atomic.AtomicLong(100);

    @org.junit.jupiter.api.BeforeEach
    void profileServiceAssignsIds() {
        org.mockito.Mockito.when(profiles.createProfile(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(inv -> NEXT_CID.incrementAndGet());
    }

    private static final String STRONG = "Str0ng-Passw0rd-Z";

    private MvcResult call(MockHttpServletRequestBuilder b, Object body, String token) throws Exception {
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return mvc.perform(b).andReturn();
    }

    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    private static volatile String cachedAdminToken;

    private String adminToken() throws Exception {
        if (cachedAdminToken != null) return cachedAdminToken;
        MvcResult login = call(post("/auth/login"), Map.of("username", "root-admin", "password", "Bootstrap-Passw0rd-X"), null);
        if (login.getResponse().getStatus() == 200) {
            JsonNode t = body(login);
            assertThat(t.get("mustChangePassword").asBoolean()).isTrue();
            assertThat(call(post("/auth/change-password"),
                    Map.of("currentPassword", "Bootstrap-Passw0rd-X", "newPassword", "Admin-New-Passw0rd-1"),
                    t.get("accessToken").asText()).getResponse().getStatus()).isEqualTo(204);
        }
        MvcResult again = call(post("/auth/login"), Map.of("username", "root-admin", "password", "Admin-New-Passw0rd-1"), null);
        assertThat(again.getResponse().getStatus()).isEqualTo(200);
        cachedAdminToken = body(again).get("accessToken").asText();
        return cachedAdminToken;
    }

    private JsonNode register(String name) throws Exception {
        MvcResult r = call(post("/auth/register"), Map.of("username", name, "email", name + "@example.com", "password", STRONG,
                "fullName", "Test Customer", "phone", "9876543210"), null);
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return body(r);
    }

    private MvcResult loginResult(String name, String pw) throws Exception {
        MvcResult r = call(post("/auth/login"), Map.of("username", name, "password", pw), null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return r;
    }

    private JsonNode login(String name, String pw) throws Exception {
        return body(loginResult(name, pw));
    }

    private static jakarta.servlet.http.Cookie refreshCookie(MvcResult r) {
        jakarta.servlet.http.Cookie c = r.getResponse().getCookie("sp_refresh");
        assertThat(c).as("refresh cookie").isNotNull();
        return c;
    }

    private MvcResult refresh(jakarta.servlet.http.Cookie cookie) throws Exception {
        MockHttpServletRequestBuilder b = post("/auth/refresh").header("X-Requested-With", "securepay-web");
        if (cookie != null) b.cookie(cookie);
        return mvc.perform(b).andReturn();
    }

    @Test
    void bootstrapAdminMustChangePasswordAndUntilThenHasNoPrivileges() throws Exception {
        MvcResult first = call(post("/auth/login"), Map.of("username", "root-admin", "password", "Bootstrap-Passw0rd-X"), null);
        if (first.getResponse().getStatus() == 200) { // not yet changed by another test
            String restricted = body(first).get("accessToken").asText();
            assertThat(call(get("/admin/users"), null, restricted).getResponse().getStatus()).isEqualTo(403);
        }
        String token = adminToken();
        assertThat(call(get("/admin/users"), null, token).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void protectedEndpointsRejectMissingAndForgedTokens() throws Exception {
        assertThat(call(get("/admin/users"), null, null).getResponse().getStatus()).isEqualTo(401);
        assertThat(call(get("/admin/users"), null, "not.a.jwt").getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void customerCannotReachAdminApisButCanReadOwnProfile() throws Exception {
        String name = "cust" + UUID.randomUUID().toString().substring(0, 8);
        register(name);
        String token = login(name, STRONG).get("accessToken").asText();

        assertThat(call(get("/admin/users"), null, token).getResponse().getStatus()).isEqualTo(403);
        assertThat(call(get("/admin/audit"), null, token).getResponse().getStatus()).isEqualTo(403);
        JsonNode me = body(call(get("/auth/me"), null, token));
        assertThat(me.get("username").asText()).isEqualTo(name);
        assertThat(me.get("permissions").toString()).contains("PAYMENT_CREATE_OWN").doesNotContain("USER_WRITE");
    }

    @Test
    void clientMistakesAreFourHundredsNotFiveHundreds() throws Exception {
        String name = "mis" + UUID.randomUUID().toString().substring(0, 8);
        register(name);
        String token = login(name, STRONG).get("accessToken").asText();
        assertThat(mvc.perform(get("/auth/change-password").header("Authorization", "Bearer " + token)).andReturn().getResponse().getStatus())
                .as("wrong method on a POST-only endpoint").isEqualTo(405);
        assertThat(mvc.perform(post("/auth/login").contentType("application/json").content("{ not json")).andReturn().getResponse().getStatus())
                .as("malformed body").isEqualTo(400);
    }

    @Test
    void refreshTokenLivesOnlyInAnHttpOnlyCookie() throws Exception {
        String name = "cok" + UUID.randomUUID().toString().substring(0, 8);
        register(name);
        MvcResult l = loginResult(name, STRONG);
        assertThat(body(l).has("refreshToken")).as("never in the JSON body").isFalse();
        String header = l.getResponse().getHeader("Set-Cookie");
        assertThat(header).contains("sp_refresh=").contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/auth");
        assertThat(header).as("a session cookie has no Max-Age").doesNotContain("Max-Age");
    }

    @Test
    void refreshRotatesAndReuseOfAnOldTokenRevokesTheWholeSession() throws Exception {
        String name = "rot" + UUID.randomUUID().toString().substring(0, 8);
        register(name);
        jakarta.servlet.http.Cookie c1 = refreshCookie(loginResult(name, STRONG));

        MvcResult second = refresh(c1);
        assertThat(second.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(second).has("refreshToken")).isFalse();
        jakarta.servlet.http.Cookie c2 = refreshCookie(second);
        assertThat(c2.getValue()).isNotEqualTo(c1.getValue());

        assertThat(refresh(c1).getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(c2).getResponse().getStatus())
                .as("the rotated token is revoked together with its family").isEqualTo(401);
    }

    @Test
    void refreshNeedsTheCookieAndTheCsrfHeader() throws Exception {
        String name = "csr" + UUID.randomUUID().toString().substring(0, 8);
        register(name);
        jakarta.servlet.http.Cookie c = refreshCookie(loginResult(name, STRONG));
        assertThat(refresh(null).getResponse().getStatus()).as("no cookie").isEqualTo(401);
        assertThat(mvc.perform(post("/auth/refresh").cookie(c)).andReturn().getResponse().getStatus())
                .as("no custom header").isEqualTo(403);
        assertThat(refresh(c).getResponse().getStatus()).as("the token was not consumed by the refused call").isEqualTo(200);
    }

    @Test
    void logoutRevokesTheRefreshTokenAndClearsTheCookie() throws Exception {
        String name = "out" + UUID.randomUUID().toString().substring(0, 8);
        register(name);
        jakarta.servlet.http.Cookie c = refreshCookie(loginResult(name, STRONG));
        MvcResult out = mvc.perform(post("/auth/logout").cookie(c).header("X-Requested-With", "securepay-web")).andReturn();
        assertThat(out.getResponse().getStatus()).isEqualTo(204);
        assertThat(out.getResponse().getHeader("Set-Cookie")).contains("sp_refresh=").contains("Max-Age=0");
        assertThat(refresh(c).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void repeatedBadPasswordsLockTheAccountEvenForTheCorrectPassword() throws Exception {
        String name = "lock" + UUID.randomUUID().toString().substring(0, 8);
        register(name);
        for (int i = 0; i < 3; i++) {
            assertThat(call(post("/auth/login"), Map.of("username", name, "password", "wrong-Password-1"), null)
                    .getResponse().getStatus()).isEqualTo(401);
        }
        MvcResult locked = call(post("/auth/login"), Map.of("username", name, "password", STRONG), null);
        assertThat(locked.getResponse().getStatus()).isEqualTo(401);
        assertThat(body(locked).get("message").asText()).isEqualTo("Invalid credentials"); // no hint about the lock

        String admin = adminToken();
        Long id = users.findByUsernameIgnoreCase(name).orElseThrow().getId();
        assertThat(call(post("/admin/users/" + id + "/unlock"), null, admin).getResponse().getStatus()).isEqualTo(200);
        login(name, STRONG);
    }

    @Test
    void unknownUserAndWrongPasswordGiveTheSameAnswer() throws Exception {
        String name = "same" + UUID.randomUUID().toString().substring(0, 8);
        register(name);
        MvcResult a = call(post("/auth/login"), Map.of("username", "nobody-" + name, "password", STRONG), null);
        MvcResult b = call(post("/auth/login"), Map.of("username", name, "password", "Wrong-Passw0rd-9"), null);
        assertThat(a.getResponse().getStatus()).isEqualTo(b.getResponse().getStatus());
        assertThat(body(a).get("message")).isEqualTo(body(b).get("message"));
    }

    @Test
    void adminLifecycleCreateAssignDeactivateWithEscalationGuards() throws Exception {
        String admin = adminToken();
        String name = "ops" + UUID.randomUUID().toString().substring(0, 8);

        MvcResult created = call(post("/admin/users"),
                Map.of("username", name, "email", name + "@example.com", "temporaryPassword", STRONG,
                        "roles", java.util.List.of("OPERATOR")), admin);
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        long id = body(created).get("id").asLong();
        assertThat(body(created).get("mustChangePassword").asBoolean()).isTrue();

        // operator gets a restricted token until the temporary password is changed
        JsonNode t = login(name, STRONG);
        assertThat(call(get("/admin/users"), null, t.get("accessToken").asText()).getResponse().getStatus()).isEqualTo(403);
        assertThat(call(post("/auth/change-password"), Map.of("currentPassword", STRONG, "newPassword", "Operator-New-Passw0rd-2"),
                t.get("accessToken").asText()).getResponse().getStatus()).isEqualTo(204);
        MvcResult fullLogin = loginResult(name, "Operator-New-Passw0rd-2");
        JsonNode full = body(fullLogin);
        jakarta.servlet.http.Cookie fullCookie = refreshCookie(fullLogin);
        assertThat(call(get("/auth/me"), null, full.get("accessToken").asText()).getResponse().getContentAsString())
                .contains("PAYMENT_REVERSE_REQUEST").doesNotContain("\"PAYMENT_REVERSE\"");
        // an operator is not an administrator
        assertThat(call(post("/admin/users"), Map.of("username", "x" + name, "email", "x" + name + "@e.com",
                "temporaryPassword", STRONG), full.get("accessToken").asText()).getResponse().getStatus()).isEqualTo(403);

        // guards: admin cannot deactivate or re-role themselves
        long adminId = users.findByUsernameIgnoreCase("root-admin").orElseThrow().getId();
        assertThat(call(post("/admin/users/" + adminId + "/deactivate"), null, admin).getResponse().getStatus()).isEqualTo(403);
        assertThat(call(put("/admin/users/" + adminId + "/roles"), Map.of("roles", java.util.List.of("CUSTOMER")), admin)
                .getResponse().getStatus()).isEqualTo(403);

        // deactivation blocks login and kills the refresh token
        assertThat(call(post("/admin/users/" + id + "/deactivate"), null, admin).getResponse().getStatus()).isEqualTo(200);
        assertThat(call(post("/auth/login"), Map.of("username", name, "password", "Operator-New-Passw0rd-2"), null)
                .getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(fullCookie).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void auditTrailRecordsSecurityEventsAndIsAppendOnly() throws Exception {
        String admin = adminToken();
        MvcResult audit = call(get("/admin/audit?size=200"), null, admin);
        assertThat(audit.getResponse().getStatus()).isEqualTo(200);
        assertThat(audit.getResponse().getContentAsString()).contains("LOGIN").contains("BOOTSTRAP_ADMIN");

        String onlyLogins = call(get("/admin/audit?size=200&action=LOGIN&outcome=SUCCESS"), null, admin).getResponse().getContentAsString();
        assertThat(onlyLogins).contains("\"action\":\"LOGIN\"").doesNotContain("BOOTSTRAP_ADMIN");
        String nothing = call(get("/admin/audit?actor=nobody-" + java.util.UUID.randomUUID()), null, admin).getResponse().getContentAsString();
        assertThat(nothing).contains("\"totalElements\":0");
        assertThatThrownBy(() -> jdbc.update("update audit_log set outcome = 'X'")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from audit_log")).hasMessageContaining("append-only");
    }

    @Test
    void jwksPublishesOnlyPublicKeyMaterial() throws Exception {
        MvcResult r = call(get("/.well-known/jwks.json"), null, null);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        String jwks = r.getResponse().getContentAsString();
        assertThat(jwks).contains("\"kty\":\"RSA\"").contains("\"kid\"");
        assertThat(jwks).doesNotContain("\"d\"").doesNotContain("\"p\"").doesNotContain("\"q\"");
    }

    @Test
    void weakAndDuplicateRegistrationsAreRejected() throws Exception {
        String name = "dup" + UUID.randomUUID().toString().substring(0, 8);
        assertThat(call(post("/auth/register"), Map.of("username", name, "email", name + "@example.com", "password", "weak", "fullName", "T C", "phone", "123456"), null)
                .getResponse().getStatus()).isEqualTo(400);
        register(name);
        assertThat(call(post("/auth/register"), Map.of("username", name, "email", "other-" + name + "@example.com", "password", STRONG, "fullName", "T C", "phone", "123456"), null)
                .getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void registeredCustomerTokenCarriesTheLinkedProfileId() throws Exception {
        String name = "cid" + UUID.randomUUID().toString().substring(0, 8);
        Long linked = users.findByUsernameIgnoreCase(register(name).get("username").asText()).orElseThrow().getCustomerId();
        assertThat(linked).isNotNull();
        String token = login(name, STRONG).get("accessToken").asText();
        String payload = new String(java.util.Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        assertThat(json.readTree(payload).get("cid").asLong()).isEqualTo(linked);
    }

    @Test
    void profileServiceOutageFailsRegistrationWithoutCreatingAnAccount() throws Exception {
        String name = "out" + UUID.randomUUID().toString().substring(0, 8);
        org.mockito.Mockito.when(profiles.createProfile(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new com.securepay.auth.service.ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "PROFILE_SERVICE_UNAVAILABLE", "down"));
        MvcResult r = call(post("/auth/register"), Map.of("username", name, "email", name + "@example.com", "password", STRONG,
                "fullName", "Test Customer", "phone", "9876543210"), null);
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
        assertThat(users.findByUsernameIgnoreCase(name)).isEmpty();
    }
}
