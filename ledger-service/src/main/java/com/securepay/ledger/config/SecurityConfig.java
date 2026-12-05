package com.securepay.ledger.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.Customizer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration
@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
public class SecurityConfig {

    /**
     * Reconciliation is the only part of this service meant for people (operators, auditors). It uses the platform's
     * JWT + permissions; everything else stays service-to-service (basic auth + internal secret).
     */
    @Bean
    @org.springframework.core.annotation.Order(1)
    public SecurityFilterChain reconciliationChain(HttpSecurity http, org.springframework.security.oauth2.jwt.JwtDecoder decoder) throws Exception {
        http.securityMatcher("/ledger/reconciliation/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(org.springframework.security.config.http.SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> j.decoder(decoder).jwtAuthenticationConverter(converter())));
        return http.build();
    }

    @Bean
    public org.springframework.security.oauth2.jwt.JwtDecoder jwtDecoder(
            @org.springframework.beans.factory.annotation.Value("${AUTH_JWKS_URI:http://auth-service:8080/.well-known/jwks.json}") String jwksUri,
            @org.springframework.beans.factory.annotation.Value("${AUTH_ISSUER:securepay-auth}") String issuer) {
        org.springframework.security.oauth2.jwt.NimbusJwtDecoder decoder =
                org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withJwkSetUri(jwksUri).build();
        decoder.setJwtValidator(org.springframework.security.oauth2.jwt.JwtValidators.createDefaultWithIssuer(issuer));
        return decoder;
    }

    /** permissions claim -> authorities verbatim; roles claim -> ROLE_x. */
    static org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter converter() {
        var c = new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter();
        c.setJwtGrantedAuthoritiesConverter(jwt -> {
            java.util.List<org.springframework.security.core.GrantedAuthority> out = new java.util.ArrayList<>();
            java.util.List<String> perms = jwt.getClaimAsStringList("permissions");
            if (perms != null) perms.forEach(p -> out.add(new org.springframework.security.core.authority.SimpleGrantedAuthority(p)));
            java.util.List<String> roles = jwt.getClaimAsStringList("roles");
            if (roles != null) roles.forEach(r -> out.add(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + r)));
            return out;
        });
        return c;
    }

    @Bean
    @org.springframework.core.annotation.Order(2)
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/ledger/**").authenticated()
                        .anyRequest().authenticated())
                .httpBasic(Customizer.withDefaults());
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(@org.springframework.beans.factory.annotation.Value("${LEDGER_USER}") String user,
                                                 @org.springframework.beans.factory.annotation.Value("${LEDGER_PASSWORD}") String password) {
        UserDetails serviceUser = User.builder()
                .username(user)
                .password(passwordEncoder().encode(password))
                .roles("SERVICE")
                .build();
        return new InMemoryUserDetailsManager(serviceUser);
    }
}
