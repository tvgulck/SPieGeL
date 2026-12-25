package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Feature 092 (FR-META-02, ADR 0120): {@link TenantConfiguration#licenceFor(String)} resolves the
 * licence of a caller from the per-level overrides with fallback to the tenant default.
 */
class TenantConfigurationLicenceTest {

  private static final URI DEFAULT = URI.create("https://example.org/licence-default");
  private static final URI INTERNAL = URI.create("https://example.org/licence-internal");
  private static final URI PUBLIC = URI.create("https://example.org/licence-public");

  /** One tenant with the given default licence and per-level overrides. */
  private static TenantConfiguration tenant(URI defaultLicence, Map<String, URI> licencePerLevel) {
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        null,
        null,
        List.of(
            new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
            new EndpointConfiguration(
                EndpointConfiguration.Kind.DOCUMENT,
                "/doc/{concept}/{id}",
                null,
                0,
                "{base}/id/{concept}/{id}")),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of(),
        new TenantConfiguration.DatasetMetadata(
            "Example domain", null, null, defaultLicence, null, null, null, null),
        "store",
        Map.of(),
        List.of("nl"),
        List.of(),
        List.of(),
        List.of(),
        null,
        null,
        List.of(),
        null,
        List.of(),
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
        licencePerLevel);
  }

  @Test
  void theOverrideWinsForItsOwnLevel() {
    TenantConfiguration tenant = tenant(DEFAULT, Map.of("INTERNAL", INTERNAL));
    assertThat(tenant.licenceFor("INTERNAL")).isEqualTo(INTERNAL);
  }

  @Test
  void theLookupIsCaseInsensitiveAndTrimmed() {
    TenantConfiguration tenant = tenant(DEFAULT, Map.of("INTERNAL", INTERNAL));
    assertThat(tenant.licenceFor(" internal ")).isEqualTo(INTERNAL);
  }

  @Test
  void aLevelWithoutOverrideFallsBackToTheTenantDefault() {
    TenantConfiguration tenant = tenant(DEFAULT, Map.of("INTERNAL", INTERNAL));
    assertThat(tenant.licenceFor("CONFIDENTIAL")).isEqualTo(DEFAULT);
  }

  @Test
  void publicFallsBackToTheDefaultWithoutAPublicKey() {
    TenantConfiguration tenant = tenant(DEFAULT, Map.of("INTERNAL", INTERNAL));
    assertThat(tenant.licenceFor("public")).isEqualTo(DEFAULT);
  }

  @Test
  void aPublicKeyWinsForPublicCallers() {
    TenantConfiguration tenant = tenant(DEFAULT, Map.of("INTERNAL", INTERNAL, "PUBLIC", PUBLIC));
    assertThat(tenant.licenceFor("public")).isEqualTo(PUBLIC);
  }

  @Test
  void noDefaultAndNoOverrideResolvesToNull() {
    TenantConfiguration tenant = tenant(null, Map.of());
    assertThat(tenant.licenceFor("public")).isNull();
    assertThat(tenant.licenceFor(null)).isNull();
  }

  @Test
  void anOverrideWithoutADefaultStillResolvesForItsOwnLevelOnly() {
    TenantConfiguration tenant = tenant(null, Map.of("INTERNAL", INTERNAL));
    assertThat(tenant.licenceFor("INTERNAL")).isEqualTo(INTERNAL);
    assertThat(tenant.licenceFor("public")).isNull();
  }
}
