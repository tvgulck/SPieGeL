package be.vlaanderen.omgeving.spiegel.application.service;

import java.util.Map;

/**
 * The ceiling on the size of a description (NFR-OPS-09, ADR 0032 decision 2): the maximum number of
 * triples one description may hold. There is a shared default, overridable per tenant.
 *
 * @param defaultMaxTriples the maximum number of triples of a description, for every tenant without
 *     its own entry; at least {@code 1}
 * @param byTenant the maximum per tenant id; may be empty
 */
public record DescriptionCeiling(int defaultMaxTriples, Map<String, Integer> byTenant) {

  /** The ceiling SPieGeL ships with: 10,000 triples per description. */
  public static final int DEFAULT_MAX_TRIPLES = 10_000;

  public DescriptionCeiling {
    if (defaultMaxTriples < 1) {
      throw new IllegalArgumentException("defaultMaxTriples must be at least 1");
    }
    byTenant = byTenant == null ? Map.of() : Map.copyOf(byTenant);
  }

  /** The ceiling of every tenant: the shipped default of {@value #DEFAULT_MAX_TRIPLES} triples. */
  public static DescriptionCeiling defaults() {
    return new DescriptionCeiling(DEFAULT_MAX_TRIPLES, Map.of());
  }

  /** A ceiling of {@code defaultMaxTriples} triples for every tenant. */
  public static DescriptionCeiling of(int defaultMaxTriples) {
    return new DescriptionCeiling(defaultMaxTriples, Map.of());
  }

  /**
   * The ceiling of one tenant.
   *
   * @param tenantId the tenant's id, or {@code null} when the request is not for one tenant
   * @return the tenant's own maximum, or the shared default
   */
  public int maxFor(String tenantId) {
    Integer max = tenantId == null ? null : byTenant.get(tenantId);
    return max != null ? max : defaultMaxTriples;
  }
}
