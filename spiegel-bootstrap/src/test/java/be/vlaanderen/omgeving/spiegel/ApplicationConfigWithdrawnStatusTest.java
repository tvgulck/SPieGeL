package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import be.vlaanderen.omgeving.spiegel.config.TenantProperties;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Feature 060 (FR-URI-09, phase 2, ADR 0088): the bootstrap maps the tenant's {@code
 * withdrawn-status} properties to the web adapter's {@link TenantConfiguration.WithdrawnStatus} —
 * the shipped defaults ({@code owl:deprecated}, {@code adms:status}, {@code prov:invalidatedAtTime}
 * and {@code dct:isReplacedBy}) when the tenant configures none, the configured predicates when it
 * does, the defaults for the settings it omits, and no status predicates at all when it configures
 * an empty list (which disables the banner).
 */
class ApplicationConfigWithdrawnStatusTest {

  /** A tenant with only its base and the given withdrawn-status properties. */
  private static TenantProperties tenantWith(
      TenantProperties.WithdrawnStatusProperties withdrawnStatus) {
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
        null,
        null,
        withdrawnStatus,
        null);
  }

  private static TenantConfiguration.WithdrawnStatus map(TenantProperties tenant) {
    SpiegelProperties properties =
        new SpiegelProperties(Map.of(), Map.of("example", tenant), List.of(), null, null);
    WebAdapterConfiguration configuration =
        new ApplicationConfig(properties).webAdapterConfiguration();
    return configuration.tenants().get(0).withdrawnStatus();
  }

  @Test
  void theShippedDefaultsApplyWhenNotConfigured() {
    TenantConfiguration.WithdrawnStatus withdrawnStatus = map(tenantWith(null));
    assertThat(withdrawnStatus.statusPredicates())
        .containsExactly("owl:deprecated", "adms:status", "prov:invalidatedAtTime");
    assertThat(withdrawnStatus.successorPredicate()).isEqualTo("dct:isReplacedBy");
  }

  @Test
  void theConfiguredPredicatesWin() {
    TenantConfiguration.WithdrawnStatus withdrawnStatus =
        map(
            tenantWith(
                new TenantProperties.WithdrawnStatusProperties(
                    List.of("ex:status"), "ex:successor")));
    assertThat(withdrawnStatus.statusPredicates()).containsExactly("ex:status");
    assertThat(withdrawnStatus.successorPredicate()).isEqualTo("ex:successor");
  }

  @Test
  void theDefaultsFillInTheOmittedSettings() {
    TenantConfiguration.WithdrawnStatus withdrawnStatus =
        map(tenantWith(new TenantProperties.WithdrawnStatusProperties(List.of("ex:status"), null)));
    assertThat(withdrawnStatus.statusPredicates()).containsExactly("ex:status");
    assertThat(withdrawnStatus.successorPredicate()).isEqualTo("dct:isReplacedBy");
  }

  @Test
  void anEmptyListDisablesTheBanner() {
    TenantConfiguration.WithdrawnStatus withdrawnStatus =
        map(tenantWith(new TenantProperties.WithdrawnStatusProperties(List.of(), null)));
    assertThat(withdrawnStatus.statusPredicates()).isEmpty();
  }
}
