package be.vlaanderen.omgeving.spiegel.application.port.out;

/**
 * Outbound port for rate limiting (ADR 0022, decision 7). The first adapter counts in memory per
 * node, up to the configured limit divided by the number of nodes; a shared-store adapter may
 * follow. A failing helper fails open.
 */
public interface RateLimitPort {

  /**
   * Tries to count one request.
   *
   * @param clientId the caller's address as passed on by the proxy (never logged)
   * @param tenantId the tenant the request is for
   * @param kind the kind of request, e.g. the endpoint kind or {@code sparql}
   * @return {@code true} when the request is within the limit, {@code false} when it exceeds it
   *     (answered with {@code 429}, {@code Retry-After} and problem+json)
   */
  boolean tryAcquire(String clientId, String tenantId, String kind);
}
