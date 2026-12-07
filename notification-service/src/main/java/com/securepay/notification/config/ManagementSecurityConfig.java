package com.securepay.notification.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * The management port (health, Prometheus metrics) is never routed by the gateway and never published to the host;
 * only containers on the internal network can reach it. Requests arriving on it need no token so that Docker and
 * Prometheus can probe. Requests on the public port are unaffected: this chain matches by local port only.
 */
@Configuration
public class ManagementSecurityConfig {

    @Bean
    @Order(Integer.MIN_VALUE)
    public SecurityFilterChain managementChain(HttpSecurity http,
                                               @Value("${management.server.port:8081}") int managementPort) throws Exception {
        http.securityMatcher(request -> request.getLocalPort() == managementPort)
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(a -> a.anyRequest().permitAll());
        return http.build();
    }
}
