package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Feature 044 (FR-ES-01, phase 1 write side) and feature 062 (phase 2, ADR 0090): the tenant's
 * event-publishing settings bind from the YAML keys {@code event-publishing.enabled}, {@code
 * event-publishing.inbox-url}, {@code event-publishing.async}, {@code
 * event-publishing.max-attempts} and {@code event-publishing.backoff-seconds}, and are absent when
 * the tenant configures none.
 */
class EventPublishingBindingTest {

  @Test
  void eventPublishingBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org")
            .withProperty("spiegel.tenants.example.event-publishing.enabled", "true")
            .withProperty(
                "spiegel.tenants.example.event-publishing.inbox-url",
                "https://events.example.org/inbox")
            .withProperty("spiegel.tenants.example.event-publishing.async", "true")
            .withProperty("spiegel.tenants.example.event-publishing.max-attempts", "5")
            .withProperty("spiegel.tenants.example.event-publishing.backoff-seconds", "10");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.eventPublishing()).isNotNull();
    assertThat(tenant.eventPublishing().enabled()).isTrue();
    assertThat(tenant.eventPublishing().inboxUrl())
        .isEqualTo(java.net.URI.create("https://events.example.org/inbox"));
    assertThat(tenant.eventPublishing().async()).isTrue();
    assertThat(tenant.eventPublishing().maxAttempts()).isEqualTo(5);
    assertThat(tenant.eventPublishing().backoffSeconds()).isEqualTo(10);
  }

  @Test
  void eventPublishingIsAbsentWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.tenants.example.base", "https://data.example.org");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    TenantProperties tenant = properties.tenants().get("example");
    assertThat(tenant.eventPublishing()).isNull();
  }
}
