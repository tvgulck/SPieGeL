package be.vlaanderen.omgeving.spiegel.cache;

import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.ListPageGraph;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;

/**
 * In-memory implementation of the {@link DescriptionCache} port (ADR 0020, decisions 2 and 3): a
 * {@link ConcurrentHashMap} keyed by the {@link CacheKey}, bound to one deployment — the boot id it
 * is created with. Entries never outlive the JVM and never cross a restart, so a new boot always
 * starts with an empty cache and its own entity tags.
 *
 * <p>The cache holds descriptions (RDF graphs), never their serialisation; the media type is not
 * part of the key and is applied after the cache, when the response is rendered (ADR 0020, decision
 * 1).
 *
 * <p>Feature 048 (NFR-PERF-02, ADR 0075) makes the cache refresh-aware without changing its serving
 * semantics: every entry carries the time it was stored and the {@linkplain #put(CacheKey, Graph,
 * Supplier) reloader} that fetched it, and exposes them to the background {@link CacheRefresher}.
 * The cache itself still serves every present entry — fresh, due or stale — so a request never
 * waits for the store because of the refresh; all refresh policy (when to reload, how long a failed
 * entry may be served stale, when to drop it) lives in the refresher. A cache without a refresher
 * behaves exactly as before feature 048.
 */
public class InMemoryDescriptionCache implements DescriptionCache {

  private final String bootId;
  private final Clock clock;
  private final ConcurrentMap<CacheKey, Entry> descriptions = new ConcurrentHashMap<>();

  /**
   * Creates the cache of one boot of the application, timed by the system clock.
   *
   * @param bootId the id of this boot; also the per-boot data version of the entity tags
   */
  public InMemoryDescriptionCache(String bootId) {
    this(bootId, Clock.systemUTC());
  }

  /**
   * Creates the cache of one boot of the application with the given clock (a manual clock in tests,
   * so the background refresh can be tested without waiting).
   *
   * @param bootId the id of this boot; also the per-boot data version of the entity tags
   * @param clock the clock that timestamps the stored entries
   */
  public InMemoryDescriptionCache(String bootId, Clock clock) {
    this.bootId = Objects.requireNonNull(bootId, "bootId");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  /** The id of the boot this cache is bound to (ADR 0020, decision 3). */
  public String bootId() {
    return bootId;
  }

  @Override
  public Optional<Graph> get(CacheKey key) {
    Entry entry = descriptions.get(key);
    return entry == null ? Optional.empty() : Optional.of(entry.graph());
  }

  @Override
  public void put(CacheKey key, Graph description) {
    put(key, description, null);
  }

  @Override
  public void put(CacheKey key, Graph description, Supplier<Graph> reloader) {
    // The cached description is immutable (ADR 0020, decision 2): store a copy, so a later
    // change to the caller's graph cannot corrupt the cache. A fresh put starts a new freshness
    // interval and clears a previous refresh failure (feature 048, ADR 0075).
    descriptions.put(key, new Entry(copyOf(description), reloader, clock.millis(), null, 0, null));
  }

  /**
   * A snapshot of the entries, for the background {@link CacheRefresher} (feature 048, ADR 0075).
   */
  Map<CacheKey, Entry> entries() {
    return Map.copyOf(descriptions);
  }

  /**
   * Marks a failed refresh of an entry (feature 048, ADR 0075; backoff since feature 056, ADR
   * 0084). The first failure of a stale episode sets the bound; later failures do not move it, so
   * the entry is still dropped {@code maxStaleSeconds} after the failure that made it stale. Every
   * failure increments the consecutive-failure count and sets the time of the next attempt (the
   * backoff the refresher computed); a successful {@link #put} clears both.
   */
  void markRefreshFailed(CacheKey key, long atMillis, long nextAttemptAtMillis) {
    descriptions.computeIfPresent(
        key, (k, entry) -> entry.withRefreshFailed(atMillis, nextAttemptAtMillis));
  }

  /**
   * Drops an entry (feature 048, ADR 0075): after the stale-if-error bound, or when the data itself
   * invalidated it.
   */
  void evict(CacheKey key) {
    descriptions.remove(key);
  }

  /**
   * Copies a graph into a fresh graph; blank node identity is preserved within the copy. A list
   * page also keeps its explicit member order, so cache hits and misses serve the same carrier.
   */
  private static Graph copyOf(Graph description) {
    SimpleRDF rdf = new SimpleRDF();
    Graph copy = rdf.createGraph();
    description.iterate().forEach(copy::add);
    if (description instanceof ListPageGraph listPage) {
      return new ListPageGraph(copy, List.copyOf(listPage.memberOrder()));
    }
    return copy;
  }

  /**
   * One cached description with its refresh state (feature 048, ADR 0075; backoff since feature
   * 056, ADR 0084): the immutable graph, the reloader that fetches it again ({@code null} when the
   * entry was stored without one, in which case the refresher leaves it alone), the time it was
   * stored, the time of the first failed refresh of the current stale episode ({@code null} while
   * no refresh has failed), the number of consecutive failed refreshes of the episode and the time
   * of the next refresh attempt ({@code null} while no attempt is scheduled).
   */
  static final class Entry {

    private final Graph graph;
    private final Supplier<Graph> reloader;
    private final long storedAtMillis;
    private final Long failedAtMillis;
    private final int consecutiveFailures;
    private final Long nextAttemptAtMillis;

    Entry(
        Graph graph,
        Supplier<Graph> reloader,
        long storedAtMillis,
        Long failedAtMillis,
        int consecutiveFailures,
        Long nextAttemptAtMillis) {
      this.graph = graph;
      this.reloader = reloader;
      this.storedAtMillis = storedAtMillis;
      this.failedAtMillis = failedAtMillis;
      this.consecutiveFailures = consecutiveFailures;
      this.nextAttemptAtMillis = nextAttemptAtMillis;
    }

    Graph graph() {
      return graph;
    }

    Supplier<Graph> reloader() {
      return reloader;
    }

    long storedAtMillis() {
      return storedAtMillis;
    }

    Long failedAtMillis() {
      return failedAtMillis;
    }

    int consecutiveFailures() {
      return consecutiveFailures;
    }

    Long nextAttemptAtMillis() {
      return nextAttemptAtMillis;
    }

    /**
     * The entry after one more failed refresh: the first failure of the episode sets the stale
     * bound, later failures keep it; the consecutive-failure count grows and the next attempt is
     * scheduled.
     */
    Entry withRefreshFailed(long atMillis, long nextAttemptAtMillis) {
      return failedAtMillis == null
          ? new Entry(graph, reloader, storedAtMillis, atMillis, 1, nextAttemptAtMillis)
          : new Entry(
              graph,
              reloader,
              storedAtMillis,
              failedAtMillis,
              consecutiveFailures + 1,
              nextAttemptAtMillis);
    }
  }
}
