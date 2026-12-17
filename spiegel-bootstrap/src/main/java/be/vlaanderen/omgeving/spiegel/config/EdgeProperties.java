package be.vlaanderen.omgeving.spiegel.config;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The optional edge settings under the {@code spiegel} prefix that are not part of {@link
 * SpiegelProperties}: the number of nodes SPieGeL runs on, and the shared defaults for the rate
 * limits (ADR 0022, decisions 5 and 7) and the ceiling on a description's size (NFR-OPS-09), each
 * overridable per tenant. Every key is optional; the defaults apply when a key is absent.
 *
 * @param nodes the number of nodes SPieGeL runs on; every node counts up to a rate limit divided by
 *     this number (ADR 0022, decision 7). {@code 1} by default
 * @param defaults the shared defaults, with per-tenant overrides
 */
@ConfigurationProperties(prefix = "spiegel")
public record EdgeProperties(Integer nodes, Defaults defaults) {

  public EdgeProperties {
    if (nodes == null || nodes < 1) {
      nodes = 1;
    }
    if (defaults == null) {
      defaults = new Defaults(null, null, null, null);
    }
  }

  /**
   * The shared defaults: the ceiling on a description's size, the rate limits per kind of request
   * in one fixed window, and the overrides of single tenants.
   *
   * @param maxDescriptionTriples the ceiling on the number of triples of one description, shared by
   *     all tenants (NFR-OPS-09)
   * @param limitsWindowSeconds the fixed window of the rate limiter in seconds; also the {@code
   *     Retry-After} of a {@code 429}
   * @param limits requests per window per kind of request, shared by all tenants; the kind {@code
   *     default} applies to every kind without an entry of its own, and {@code sparql} is stricter
   * @param tenants the overrides per tenant id
   */
  public record Defaults(
      Integer maxDescriptionTriples,
      Integer limitsWindowSeconds,
      Map<String, Integer> limits,
      Map<String, TenantDefaults> tenants) {

    public Defaults {
      if (limits == null) {
        limits = Map.of();
      }
      if (tenants == null) {
        tenants = Map.of();
      }
    }
  }

  /** The overrides of one tenant. */
  public record TenantDefaults(Integer maxDescriptionTriples, Map<String, Integer> limits) {}
}
