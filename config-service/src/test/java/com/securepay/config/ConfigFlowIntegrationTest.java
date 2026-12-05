package com.securepay.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Real MySQL: maker-checker on parameters, atomic apply with history, internal secret-guarded read. */
@Testcontainers
@SpringBootTest(properties = "INTERNAL_SECRET=test-internal-secret")
@AutoConfigureMockMvc
class ConfigFlowIntegrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withCommand("mysqld", "--log-bin-trust-function-creators=1");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    private static RequestPostProcessor user(String id, String... perms) {
        return jwt().jwt(j -> j.subject(id).claim("username", "u" + id))
                .authorities(Arrays.stream(perms).map(SimpleGrantedAuthority::new).toArray(GrantedAuthority[]::new));
    }

    private static final RequestPostProcessor MAKER = user("1", "CONFIG_REQUEST", "CONFIG_READ");
    private static RequestPostProcessor checker(String id) { return user(id, "CONFIG_APPROVE", "CONFIG_READ"); }

    private MvcResult call(MockHttpServletRequestBuilder b, Object body, RequestPostProcessor auth) throws Exception {
        if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (auth != null) b.with(auth);
        return mvc.perform(b).andReturn();
    }

    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    private long request(String key, String value) throws Exception {
        MvcResult r = call(post("/config/changes"), Map.of("module", "payment", "key", key, "value", value, "reason", "tuning"), MAKER);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(202);
        return body(r).get("id").asLong();
    }

    private String internalValue(String key) throws Exception {
        MvcResult r = mvc.perform(get("/internal/config/payment").header("X-Internal-Secret", "test-internal-secret")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        for (JsonNode n : body(r)) if (key.equals(n.get("key").asText())) return n.get("value").asText();
        throw new AssertionError("missing " + key);
    }

    @Test
    void seededCatalogueIsReadableByServicesOnlyWithTheInternalSecret() throws Exception {
        assertThat(internalValue("payment.enabled")).isEqualTo("true");
        assertThat(mvc.perform(get("/internal/config/payment")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(mvc.perform(get("/internal/config/payment").header("X-Internal-Secret", "wrong")).andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(call(get("/config"), null, null).getResponse().getStatus()).isEqualTo(401);
        assertThat(call(get("/config"), null, user("9", "PAYMENT_READ_OWN")).getResponse().getStatus()).isEqualTo(403);
        assertThat(call(get("/config"), null, user("9", "CONFIG_READ")).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void changeNeedsADifferentApproverAndOnlyThenTakesEffectWithHistory() throws Exception {
        long id = request("payment.max-amount", "250000");
        assertThat(internalValue("payment.max-amount")).as("a request alone changes nothing").isEqualTo("100000.00");

        // the maker cannot approve, nor can someone without the approve permission
        assertThat(call(post("/config/changes/" + id + "/approve"), Map.of(), user("1", "CONFIG_APPROVE")).getResponse().getStatus()).isEqualTo(403);
        assertThat(call(post("/config/changes/" + id + "/approve"), Map.of(), MAKER).getResponse().getStatus()).isEqualTo(403);
        assertThat(internalValue("payment.max-amount")).isEqualTo("100000.00");

        MvcResult ok = call(post("/config/changes/" + id + "/approve"), Map.of("note", "ok"), checker("2"));
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        assertThat(internalValue("payment.max-amount")).isEqualTo("250000.00");

        JsonNode hist = body(call(get("/config/payment/payment.max-amount/history"), null, user("9", "CONFIG_READ")));
        assertThat(hist.get(0).get("oldValue").asText()).isEqualTo("100000.00");
        assertThat(hist.get(0).get("newValue").asText()).isEqualTo("250000.00");
        assertThat(hist.get(0).get("requestedBy").asText()).isEqualTo("u1");
        assertThat(hist.get(0).get("approvedBy").asText()).isEqualTo("u2");

        // already decided
        assertThat(call(post("/config/changes/" + id + "/approve"), Map.of(), checker("3")).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void selfApprovalIsRefusedByTheServiceItselfEvenWithBothPermissions() throws Exception {
        String before = internalValue("payment.min-amount");
        long id = request("payment.min-amount", "0.0123");
        RequestPostProcessor both = user("1", "CONFIG_REQUEST", "CONFIG_APPROVE");
        MvcResult r = call(post("/config/changes/" + id + "/approve"), Map.of(), both);
        assertThat(r.getResponse().getStatus()).isEqualTo(403);
        assertThat(body(r).get("errorCode").asText()).isEqualTo("SELF_APPROVAL");
        assertThat(internalValue("payment.min-amount")).isEqualTo(before);
        call(post("/config/changes/" + id + "/reject"), Map.of("note", "cleanup"), checker("2"));
    }

    @Test
    void invalidUnknownDuplicateAndUnchangedRequestsAreRejected() throws Exception {
        assertThat(call(post("/config/changes"), Map.of("module", "payment", "key", "payment.max-amount", "value", "abc", "reason", "x"), MAKER)
                .getResponse().getStatus()).isEqualTo(400);
        assertThat(call(post("/config/changes"), Map.of("module", "payment", "key", "payment.max-amount", "value", "5000000", "reason", "x"), MAKER)
                .getResponse().getStatus()).as("above the allowed maximum").isEqualTo(400);
        assertThat(call(post("/config/changes"), Map.of("module", "payment", "key", "nope", "value", "1", "reason", "x"), MAKER)
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(call(post("/config/changes"), Map.of("module", "payment", "key", "payment.enabled", "value", "true", "reason", "x"), MAKER)
                .getResponse().getStatus()).as("unchanged").isEqualTo(400);

        long id = request("payment.enabled", "false");
        assertThat(call(post("/config/changes"), Map.of("module", "payment", "key", "payment.enabled", "value", "false", "reason", "again"), user("5", "CONFIG_REQUEST"))
                .getResponse().getStatus()).as("one pending change per property").isEqualTo(409);
        assertThat(call(post("/config/changes/" + id + "/reject"), Map.of("note", " "), checker("2")).getResponse().getStatus()).isEqualTo(400);
        assertThat(call(post("/config/changes/" + id + "/reject"), Map.of("note", "not now"), checker("2")).getResponse().getStatus()).isEqualTo(200);
        assertThat(internalValue("payment.enabled")).isEqualTo("true");
    }

    @Test
    void staleRequestIsNotAppliedAndStaysPending() throws Exception {
        long first = request("payment.max-amount", "300000");
        jdbc.update("update config_change_requests set status = 'REJECTED' where id = ?", first); // free the pending slot
        long second = request("payment.max-amount", "310000");
        // simulate the property changing underneath (as an approved change would)
        jdbc.update("update sys_properties set version = version + 1 where prop_key = 'payment.max-amount'");
        MvcResult r = call(post("/config/changes/" + second + "/approve"), Map.of(), checker("2"));
        assertThat(r.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(r).get("errorCode").asText()).isEqualTo("STALE_REQUEST");
        assertThat(jdbc.queryForObject("select status from config_change_requests where id = ?", String.class, second))
                .as("decision rolled back with the failed apply").isEqualTo("PENDING");
        call(post("/config/changes/" + second + "/reject"), Map.of("note", "stale"), checker("2"));
    }

    @Test
    void concurrentApproversApplyExactlyOnce() throws Exception {
        long id = request("payment.min-amount", "0.50");
        int n = 6;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String who = "c" + (10 + i);
            results.add(pool.submit(() -> {
                start.await();
                return call(post("/config/changes/" + id + "/approve"), Map.of(), checker(who)).getResponse().getStatus();
            }));
        }
        start.countDown();
        int ok = 0;
        for (Future<Integer> f : results) if (f.get(60, TimeUnit.SECONDS) == 200) ok++;
        pool.shutdown();
        assertThat(ok).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from sys_property_history where prop_key = 'payment.min-amount' and new_value = '0.50'", Integer.class)).isEqualTo(1);
    }

    @Test
    void historyIsAppendOnly() {
        assertThatThrownBy(() -> jdbc.update("update sys_property_history set reason = 'x'")).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from sys_property_history")).hasMessageContaining("append-only");
    }
}
