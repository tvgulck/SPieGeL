package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import be.vlaanderen.omgeving.spiegel.application.port.out.RateLimitPort;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The first {@link RateLimitPort} adapter (ADR 0022, decision 7): it counts in memory on this node,
 * in a fixed window, up to the configured limit divided by the number of nodes. Counters are keyed
 * by client, tenant and kind of request; the client's address never reaches a log (ADR 0018). A
 * later adapter may count in a shared store instead; this one needs no stateful component, and a
 * flood that reaches it is still held to a limit per node.
 */
@Component
public class RateLimiter implements RateLimitPort {

  /**
   * Above this many counters, the counters of a window that has passed are dropped: they are tiny,
   * but a flood of distinct addresses should not grow the map without bound.
   */
  private static final int MAX_COUNTERS = 100_000;

  private final RateLimitProperties properties;
  private final ConcurrentHashMap<String, Counter> counters = new ConcurrentHashMap<>();

  public RateLimiter(RateLimitProperties properties) {
    this.properties = Objects.requireNonNull(properties, "properties");
  }

  @Override
  public boolean tryAcquire(String clientId, String tenantId, String kind) {
    int limit = properties.limitFor(tenantId, kind);
    long windowStart = windowStartOf(System.currentTimeMillis());
    if (counters.size() > MAX_COUNTERS) {
      // Benign race on windowStart: a stale counter is simply kept a little longer.
      counters.values().removeIf(counter -> counter.windowStart != windowStart);
    }
    String key = clientId + '\n' + tenantId + '\n' + kind;
    Counter counter = counters.computeIfAbsent(key, k -> new Counter());
    synchronized (counter) {
      if (counter.windowStart != windowStart) {
        counter.windowStart = windowStart;
        counter.count = 0;
      }
      counter.count++;
      return counter.count <= limit;
    }
  }

  /** Clears all counters; for tests. */
  public void reset() {
    counters.clear();
  }

  /** The start, in epoch seconds, of the fixed window the timestamp falls in. */
  private long windowStartOf(long timestampMillis) {
    long second = timestampMillis / 1000;
    return second - Math.floorMod(second, properties.windowSeconds());
  }

  /** One counter per client, tenant and kind: the window it belongs to and the requests counted. */
  private static final class Counter {
    private long windowStart;
    private int count;
  }
}
