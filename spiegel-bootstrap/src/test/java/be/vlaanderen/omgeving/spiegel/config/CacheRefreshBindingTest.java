package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Feature 048 (NFR-PERF-02, ADR 0075) and feature 056 (ADR 0084): the tenant's background
 * cache-refresh settings bind from the YAML keys {@code cache-refresh.enabled}, {@code
 * cache-refresh.ttl-seconds}, {@code cache-refresh.refresh-ahead-seconds}, {@code
 * cache-refresh.max-stale-seconds} and {@code cache-refresh.max-backoff-seconds}, and are absent
 * when the tenant configures none.
 */
class CacheRefreshBindingTest {

  @Test
  void cacheRefreshBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty("spiegel.tenants.example.cache-refresh.enabled", "true")
            .withProperty("spiegel.tenants.example.cache-refresh.ttl-seconds", "120")
            .withProperty("spiegel.tenants.example.cache-refresh.refresh-ahead-seconds", "15")
            .withProperty("spiegel.tenants.example.cache-refresh.max-stale-seconds", "45")
            .withProperty("spiegel.tenants.example.cache-refresh.max-backoff-seconds", "90");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.cacheRefresh()).isNotNull();
    assertThat(tenant.cacheRefresh().enabled()).isTrue();
    assertThat(tenant.cacheRefresh().ttlSeconds()).isEqualTo(120);
    assertThat(tenant.cacheRefresh().refreshAheadSeconds()).isEqualTo(15);
    assertThat(tenant.cacheRefresh().maxStaleSeconds()).isEqualTo(45);
    assertThat(tenant.cacheRefresh().maxBackoffSeconds()).isEqualTo(90);
  }

  @Test
  void cacheRefreshIsAbsentWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.cacheRefresh()).isNull();
  }
}
