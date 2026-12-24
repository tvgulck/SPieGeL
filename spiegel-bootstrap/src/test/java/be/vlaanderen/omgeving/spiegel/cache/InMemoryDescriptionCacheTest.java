package be.vlaanderen.omgeving.spiegel.cache;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache.CacheKey;
import be.vlaanderen.omgeving.spiegel.model.ListPageGraph;
import java.util.List;
import java.util.function.Supplier;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;

/**
 * Tests of the refresh-aware in-memory description cache (feature 048, ADR 0075; backoff state
 * since feature 056, ADR 0084): entries carry their storage time and reloader for the background
 * refresher, a fresh put clears a previous refresh failure, the first failure of a stale episode
 * sets the bound while later failures grow the consecutive-failure count and move the next attempt,
 * and a cache without a refresher serves exactly what it was given.
 */
class InMemoryDescriptionCacheTest {

  private static final CacheKey KEY =
      new CacheKey(
          "example",
          "example:/doc/{concept}/{id}",
          "https://data.example.org",
          "/id/organisatie",
          "42",
          "default",
          "public");

  private final MutableClock clock = new MutableClock();
  private final InMemoryDescriptionCache cache = new InMemoryDescriptionCache("test-boot", clock);

  private static Graph graph(String value) {
    SimpleRDF rdf = new SimpleRDF();
    Graph graph = rdf.createGraph();
    graph.add(
        rdf.createIRI("https://data.example.org/id/organisatie/42"),
        rdf.createIRI("http://example.org/p"),
        rdf.createLiteral(value));
    return graph;
  }

  @Test
  void servesWhatItWasGivenAndKeepsItsBootId() {
    assertThat(cache.bootId()).isEqualTo("test-boot");
    assertThat(cache.get(KEY)).isEmpty();

    cache.put(KEY, graph("value"));

    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(g.size()).isEqualTo(1));
  }

  @Test
  void storesACopySoALaterChangeCannotCorruptTheCache() {
    SimpleRDF rdf = new SimpleRDF();
    Graph original = graph("value");
    cache.put(KEY, original);
    original.add(
        rdf.createIRI("https://data.example.org/id/organisatie/42"),
        rdf.createIRI("http://example.org/q"),
        rdf.createLiteral("later"));

    assertThat(cache.get(KEY)).hasValueSatisfying(g -> assertThat(g.size()).isEqualTo(1));
  }

  @Test
  void cacheHitServesTheSameMemberOrderAsTheSourceGraph() {
    Graph delegate = graph("value");
    ListPageGraph original =
        new ListPageGraph(
            delegate,
            List.of(
                "https://example.org/c",
                "https://example.org/a",
                "https://example.org/c",
                "https://example.org/b"));

    cache.put(KEY, original);

    assertThat(original.memberOrder())
        .containsExactly("https://example.org/c", "https://example.org/a", "https://example.org/b");
    assertThat(cache.get(KEY))
        .hasValueSatisfying(
            cached -> {
              // RED first: the existing copyOf loop returns a plain graph and drops the carrier.
              assertThat(cached).isInstanceOf(ListPageGraph.class);
              assertThat(((ListPageGraph) cached).memberOrder())
                  .containsExactlyElementsOf(original.memberOrder());
              assertThat(cached.size()).isEqualTo(1L);
            });
  }

  @Test
  void timestampsTheEntryAndRegistersTheReloader() {
    Supplier<Graph> reloader = () -> graph("new");
    clock.advanceSeconds(5);
    cache.put(KEY, graph("value"), reloader);

    InMemoryDescriptionCache.Entry entry = cache.entries().get(KEY);
    assertThat(entry.storedAtMillis()).isEqualTo(5000);
    assertThat(entry.reloader()).isSameAs(reloader);
    assertThat(entry.failedAtMillis()).isNull();
    assertThat(entry.consecutiveFailures()).isZero();
    assertThat(entry.nextAttemptAtMillis()).isNull();
  }

  @Test
  void firstFailureSetsTheBoundAndLaterFailuresGrowTheCountAndMoveTheNextAttempt() {
    cache.put(KEY, graph("value"), () -> graph("new"));
    cache.markRefreshFailed(KEY, 1000, 1500);
    cache.markRefreshFailed(KEY, 2000, 3000);
    InMemoryDescriptionCache.Entry entry = cache.entries().get(KEY);
    // The bound of the stale episode does not move.
    assertThat(entry.failedAtMillis()).isEqualTo(1000);
    // The consecutive-failure count grows and the next attempt moves (feature 056).
    assertThat(entry.consecutiveFailures()).isEqualTo(2);
    assertThat(entry.nextAttemptAtMillis()).isEqualTo(3000);

    clock.advanceSeconds(3);
    cache.put(KEY, graph("fresh"), () -> graph("new"));
    InMemoryDescriptionCache.Entry fresh = cache.entries().get(KEY);
    assertThat(fresh.failedAtMillis()).isNull();
    assertThat(fresh.consecutiveFailures()).isZero();
    assertThat(fresh.nextAttemptAtMillis()).isNull();
    assertThat(fresh.storedAtMillis()).isEqualTo(3000);
  }

  @Test
  void evictsAnEntry() {
    cache.put(KEY, graph("value"));
    cache.evict(KEY);
    assertThat(cache.get(KEY)).isEmpty();
  }
}
