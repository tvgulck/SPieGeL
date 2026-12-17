package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import java.util.Map;

/**
 * The rate-limit configuration of the web adapter (ADR 0022, decisions 5 and 7): requests per fixed
 * window per kind of request, with shared defaults and per-tenant overrides, and the number of
 * nodes the limits are divided over. The bootstrap maps the optional YAML keys under {@code
 * spiegel.defaults.limits} (and per tenant under {@code spiegel.defaults.tenants}) to this type;
 * the adapter does not depend on {@code spiegel-bootstrap}.
 *
 * @param limits requests per window per kind, shared by all tenants; the kind {@code default}
 *     applies to every kind without an entry of its own, and {@code sparql} is stricter by default
 *     (NFR-OPS-08)
 * @param tenantLimits overrides per tenant: tenant id to kind to requests per window
 * @param windowSeconds the fixed window in seconds, {@code 60} by default, so the limits are
 *     requests per minute; also the value of {@code Retry-After} on a {@code 429}
 * @param nodes the number of nodes SPieGeL runs on; every node counts up to the limit divided by
 *     this number (ADR 0022, decision 7)
 */
public record RateLimitProperties(
    Map<String, Integer> limits,
    Map<String, Map<String, Integer>> tenantLimits,
    int windowSeconds,
    int nodes) {

  /** The kind that a limit applies to when no kind of its own is configured. */
  public static final String DEFAULT_KIND = "default";

  /** The kind of a {@code /sparql} endpoint, which has a stricter limit (NFR-OPS-08). */
  public static final String SPARQL_KIND = "sparql";

  /** The fixed window of the in-memory limiter: 60 seconds, so the limits are per minute. */
  public static final int DEFAULT_WINDOW_SECONDS = 60;

  /** The shared default limit: 600 requests per minute per client, tenant and kind. */
  public static final int DEFAULT_LIMIT_PER_WINDOW = 600;

  /** The stricter limit for {@code /sparql}: 60 requests per minute per client and tenant. */
  public static final int SPARQL_LIMIT_PER_WINDOW = 60;

  public RateLimitProperties {
    limits = limits == null ? Map.of() : Map.copyOf(limits);
    tenantLimits = tenantLimits == null ? Map.of() : Map.copyOf(tenantLimits);
    if (windowSeconds < 1) {
      windowSeconds = DEFAULT_WINDOW_SECONDS;
    }
    if (nodes < 1) {
      nodes = 1;
    }
  }

  /** The limits SPieGeL ships with: 600 per minute per kind, 60 per minute for {@code sparql}. */
  public static RateLimitProperties defaults() {
    return new RateLimitProperties(
        Map.of(DEFAULT_KIND, DEFAULT_LIMIT_PER_WINDOW, SPARQL_KIND, SPARQL_LIMIT_PER_WINDOW),
        Map.of(),
        DEFAULT_WINDOW_SECONDS,
        1);
  }

  /**
   * The limit of one tenant and kind on one node: the configured limit divided by the number of
   * nodes (ADR 0022, decision 7). A tenant's own entry wins over the shared default, a kind's own
   * entry over the kind {@code default}, and at least one request per window is always counted.
   *
   * @param tenantId the tenant the request is for
   * @param kind the kind of request, e.g. {@code document} or {@code sparql}
   * @return the number of requests this node counts in one window before it answers {@code 429}
   */
  public int limitFor(String tenantId, String kind) {
    Map<String, Integer> tenant = tenantId == null ? null : tenantLimits.get(tenantId);
    String effectiveKind = kind == null ? DEFAULT_KIND : kind;
    Integer limit = null;
    if (tenant != null) {
      limit =
          tenant.containsKey(effectiveKind) ? tenant.get(effectiveKind) : tenant.get(DEFAULT_KIND);
    }
    if (limit == null) {
      limit =
          limits.containsKey(effectiveKind) ? limits.get(effectiveKind) : limits.get(DEFAULT_KIND);
    }
    if (limit == null) {
      limit = DEFAULT_LIMIT_PER_WINDOW;
    }
    return Math.max(1, limit / nodes);
  }
}
