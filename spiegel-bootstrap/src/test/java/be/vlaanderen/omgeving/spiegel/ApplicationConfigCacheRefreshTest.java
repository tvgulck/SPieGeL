package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Feature 048 (NFR-PERF-02, ADR 0075): the bootstrap maps the tenant's {@code cache-refresh}
 * properties to the web adapter's {@link TenantConfiguration.CacheRefresh} — disabled with the
 * shared defaults when the tenant configures none, the configured values when it does, the defaults
 * for the settings it omits — and an invalid setting fails the boot at the mapping.
 */
class ApplicationConfigCacheRefreshTest {

  /** A tenant with only its base and the given cache-refresh properties. */
  private static TenantProperties tenantWith(TenantProperties.CacheRefreshProperties cacheRefresh) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        cacheRefresh,
        null,
        null,
        null);
  }

  private static TenantConfiguration.CacheRefresh map(TenantProperties tenant) {
    SpiegelProperties properties =
        new SpiegelProperties(Map.of(), Map.of("example", tenant), List.of(), null, null);
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    return configuration.tenants().get(0).cacheRefresh();
  }

  @Test
  void disabledWithTheSharedDefaultsWhenTheTenantConfiguresNone() {
    TenantConfiguration.CacheRefresh cacheRefresh = map(tenantWith(null));
    assertThat(cacheRefresh).isEqualTo(TenantConfiguration.CacheRefresh.DEFAULT);
    assertThat(cacheRefresh.enabled()).isFalse();
  }

  @Test
  void mapsTheConfiguredValues() {
    TenantConfiguration.CacheRefresh cacheRefresh =
        map(tenantWith(new TenantProperties.CacheRefreshProperties(true, 120L, 15L, 45L, 90L)));
    assertThat(cacheRefresh.enabled()).isTrue();
    assertThat(cacheRefresh.ttlSeconds()).isEqualTo(120);
    assertThat(cacheRefresh.refreshAheadSeconds()).isEqualTo(15);
    assertThat(cacheRefresh.maxStaleSeconds()).isEqualTo(45);
    assertThat(cacheRefresh.maxBackoffSeconds()).isEqualTo(90);
  }

  @Test
  void appliesTheDefaultsForTheSettingsTheTenantOmits() {
    TenantConfiguration.CacheRefresh cacheRefresh =
        map(tenantWith(new TenantProperties.CacheRefreshProperties(true, null, null, null, null)));
    assertThat(cacheRefresh.enabled()).isTrue();
    assertThat(cacheRefresh.ttlSeconds())
        .isEqualTo(TenantConfiguration.CacheRefresh.DEFAULT_TTL_SECONDS);
    assertThat(cacheRefresh.refreshAheadSeconds())
        .isEqualTo(TenantConfiguration.CacheRefresh.DEFAULT_REFRESH_AHEAD_SECONDS);
    assertThat(cacheRefresh.maxStaleSeconds())
        .isEqualTo(TenantConfiguration.CacheRefresh.DEFAULT_MAX_STALE_SECONDS);
    assertThat(cacheRefresh.maxBackoffSeconds())
        .isEqualTo(TenantConfiguration.CacheRefresh.DEFAULT_MAX_BACKOFF_SECONDS);
  }

  @Test
  void anInvalidSettingFailsTheBootAtTheMapping() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.CacheRefreshProperties(true, 60L, 60L, 30L, 60L))));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.CacheRefreshProperties(true, 0L, 10L, 30L, 60L))));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.CacheRefreshProperties(true, 60L, 10L, -1L, 60L))));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.CacheRefreshProperties(true, 60L, 10L, 30L, 0L))));
  }
}
