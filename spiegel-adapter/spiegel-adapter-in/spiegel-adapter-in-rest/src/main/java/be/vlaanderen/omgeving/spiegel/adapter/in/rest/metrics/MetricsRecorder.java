package be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Records SPieGeL's own metrics per tenant and endpoint (NFR-OPS-05): every answered description or
 * list as a timer {@code spiegel.requests} with the tags tenant, endpoint, format and status, a
 * counter {@code spiegel.descriptions.incomplete} for descriptions that reached the ceiling
 * (NFR-OPS-09), and a counter {@code spiegel.rate_limited} for answered {@code 429}s (NFR-OPS-08).
 * The registry comes from the actuator; without one — in a plain unit test — every method is a
 * no-op.
 */
@Component
public class MetricsRecorder {

  /** Timer of every answered request, tagged by tenant, endpoint, format and status. */
  public static final String REQUESTS = "spiegel.requests";

  /** Counter of descriptions served with the incomplete mark (NFR-OPS-09). */
  public static final String INCOMPLETE = "spiegel.descriptions.incomplete";

  /** Counter of rate-limited requests (NFR-OPS-08). */
  public static final String RATE_LIMITED = "spiegel.rate_limited";

  /**
   * Counter of failed background cache refreshes (NFR-PERF-02, features 048 and 059): the same
   * meter the bootstrap's description refresher increments, tagged by tenant. The web adapter's
   * refreshed caches — the front-page blocks and the portal discovery (feature 059, ADR 0087) —
   * increment it through their own meter registry.
   */
  public static final String CACHE_REFRESH_FAILURES = "spiegel.cache.refresh.failures";

  private final MeterRegistry registry;

  public MetricsRecorder(ObjectProvider<MeterRegistry> registry) {
    this.registry = registry.getIfAvailable();
  }

  /**
   * Records one answered request.
   *
   * @param tenant the tenant id, {@code "none"} when the request matched no tenant
   * @param endpoint the endpoint path, {@code "none"} when the request matched no endpoint
   * @param format the served format: a {@code RdfFormat} token or {@code html}
   * @param status the response status
   * @param durationMs the time the request took in milliseconds
   */
  public void recordRequest(
      String tenant, String endpoint, String format, int status, long durationMs) {
    if (registry == null) {
      return;
    }
    Timer.builder(REQUESTS)
        .tag("tenant", tenant)
        .tag("endpoint", endpoint)
        .tag("format", format)
        .tag("status", String.valueOf(status))
        .register(registry)
        .record(durationMs, TimeUnit.MILLISECONDS);
  }

  /** Records one description that reached the ceiling and was served incomplete (NFR-OPS-09). */
  public void recordIncomplete(String tenant) {
    if (registry == null) {
      return;
    }
    registry.counter(INCOMPLETE, "tenant", tenant).increment();
  }

  /** Records one rate-limited request (NFR-OPS-08). */
  public void recordRateLimited(String tenant, String kind) {
    if (registry == null) {
      return;
    }
    registry.counter(RATE_LIMITED, "tenant", tenant, "kind", kind).increment();
  }
}
