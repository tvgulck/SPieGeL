package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * The security filter chain of the web adapter (FR-AC-01): SPieGeL authorises at the data, not at
 * the URL, so every request is permitted and the resource server only decodes a bearer token when
 * one is present — an unauthenticated caller is simply the {@code public} level. The issuer and
 * claims are configured with the standard {@code spring.security.oauth2.resourceserver.jwt.*}
 * properties (the platform's OpenID Connect provider). CSRF is off: the API authenticates with
 * bearer tokens, not cookies, and POSTs a query.
 */
@Configuration
public class SecurityConfig {

  /**
   * With an issuer configured (the platform's OIDC provider), bearer tokens are decoded as JWTs.
   */
  @Bean
  @Order(1)
  @ConditionalOnProperty(name = "spring.security.oauth2.resourceserver.jwt.issuer-uri")
  SecurityFilterChain securityFilterChainWithJwt(HttpSecurity http) throws Exception {
    http.csrf(csrf -> csrf.disable())
        .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
        .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()));
    return http.build();
  }

  /** Fallback chain: every request is permitted and anonymous (public level). */
  @Bean
  @Order(2)
  SecurityFilterChain securityFilterChainPermitAll(HttpSecurity http) throws Exception {
    http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
    return http.build();
  }
}
