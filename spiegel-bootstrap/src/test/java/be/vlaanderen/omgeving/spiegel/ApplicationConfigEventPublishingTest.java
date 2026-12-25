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
 * Feature 062 (FR-ES-01, phase 2 write side, ADR 0090): the bootstrap maps the tenant's {@code
 * event-publishing} properties to the web adapter's {@link TenantConfiguration.EventPublishing} —
 * disabled with the shared defaults when the tenant configures none, the configured values when it
 * does (including the asynchronous delivery of phase 2), the defaults for the settings it omits —
 * and an invalid setting fails the boot at the mapping.
 */
class ApplicationConfigEventPublishingTest {

  private static final URI INBOX = URI.create("https://events.example.org/inbox");

  /** A tenant with only its base and the given event-publishing properties. */
  private static TenantProperties tenantWith(
      TenantProperties.EventPublishingProperties eventPublishing) {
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
        eventPublishing,
        null,
        null,
        null,
        null);
  }

  private static TenantConfiguration.EventPublishing map(TenantProperties tenant) {
    SpiegelProperties properties =
        new SpiegelProperties(Map.of(), Map.of("example", tenant), List.of(), null, null);
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    return configuration.tenants().get(0).eventPublishing();
  }

  @Test
  void disabledWithTheSharedDefaultsWhenTheTenantConfiguresNone() {
    TenantConfiguration.EventPublishing eventPublishing = map(tenantWith(null));
    assertThat(eventPublishing).isEqualTo(TenantConfiguration.EventPublishing.DEFAULT);
    assertThat(eventPublishing.enabled()).isFalse();
    assertThat(eventPublishing.async()).isFalse();
  }

  @Test
  void mapsTheConfiguredValues() {
    TenantConfiguration.EventPublishing eventPublishing =
        map(tenantWith(new TenantProperties.EventPublishingProperties(true, INBOX, true, 5, 10L)));
    assertThat(eventPublishing.enabled()).isTrue();
    assertThat(eventPublishing.inboxUrl()).isEqualTo(INBOX);
    assertThat(eventPublishing.async()).isTrue();
    assertThat(eventPublishing.maxAttempts()).isEqualTo(5);
    assertThat(eventPublishing.backoffSeconds()).isEqualTo(10);
  }

  @Test
  void appliesTheDefaultsForTheSettingsTheTenantOmits() {
    TenantConfiguration.EventPublishing eventPublishing =
        map(
            tenantWith(
                new TenantProperties.EventPublishingProperties(true, INBOX, null, null, null)));
    assertThat(eventPublishing.enabled()).isTrue();
    assertThat(eventPublishing.async()).isFalse();
    assertThat(eventPublishing.maxAttempts())
        .isEqualTo(TenantConfiguration.EventPublishing.DEFAULT_MAX_ATTEMPTS);
    assertThat(eventPublishing.backoffSeconds())
        .isEqualTo(TenantConfiguration.EventPublishing.DEFAULT_BACKOFF_SECONDS);
  }

  @Test
  void anInvalidSettingFailsTheBootAtTheMapping() {
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.EventPublishingProperties(true, INBOX, true, 0, 1L))));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.EventPublishingProperties(
                            true, INBOX, true, 3, -1L))));
    assertThatIllegalArgumentException()
        .isThrownBy(
            () ->
                map(
                    tenantWith(
                        new TenantProperties.EventPublishingProperties(
                            true, null, null, null, null))));
  }
}
