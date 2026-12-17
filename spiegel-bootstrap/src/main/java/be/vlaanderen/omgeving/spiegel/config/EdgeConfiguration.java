package be.vlaanderen.omgeving.spiegel.config;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RateLimitProperties;
import be.vlaanderen.omgeving.spiegel.application.service.DescriptionCeiling;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Exposes the optional edge settings of {@link EdgeProperties} as beans for the web adapter and the
 * application services: the {@link RateLimitProperties} of the in-memory {@code RateLimitPort}
 * adapter (ADR 0022, decision 7) and the {@link DescriptionCeiling} of {@code GetResourceService}
 * (NFR-OPS-09). This configuration is additive to {@code ApplicationConfig}, which it does not
 * change: the YAML keys under {@code spiegel.nodes} and {@code spiegel.defaults} are optional, and
 * the beans carry the shipped defaults when they are absent.
 */
@Configuration
@EnableConfigurationProperties(EdgeProperties.class)
public class EdgeConfiguration {

  /** Maps the YAML rate limits to the web adapter's configuration type. */
  @Bean
  RateLimitProperties rateLimitProperties(EdgeProperties properties) {
    EdgeProperties.Defaults defaults = properties.defaults();
    Map<String, Map<String, Integer>> tenantLimits = new HashMap<>();
    defaults
        .tenants()
        .forEach(
            (tenantId, tenant) -> {
              if (tenant.limits() != null && !tenant.limits().isEmpty()) {
                tenantLimits.put(tenantId, tenant.limits());
              }
            });
    int windowSeconds =
        defaults.limitsWindowSeconds() != null
            ? defaults.limitsWindowSeconds()
            : RateLimitProperties.DEFAULT_WINDOW_SECONDS;
    return new RateLimitProperties(
        defaults.limits(), tenantLimits, windowSeconds, properties.nodes());
  }

  /** Maps the YAML description ceiling to the application service's configuration type. */
  @Bean
  DescriptionCeiling descriptionCeiling(EdgeProperties properties) {
    EdgeProperties.Defaults defaults = properties.defaults();
    Map<String, Integer> byTenant = new HashMap<>();
    defaults
        .tenants()
        .forEach(
            (tenantId, tenant) -> {
              if (tenant.maxDescriptionTriples() != null) {
                byTenant.put(tenantId, tenant.maxDescriptionTriples());
              }
            });
    int defaultMax =
        defaults.maxDescriptionTriples() != null
            ? defaults.maxDescriptionTriples()
            : DescriptionCeiling.DEFAULT_MAX_TRIPLES;
    return new DescriptionCeiling(defaultMax, byTenant);
  }
}
