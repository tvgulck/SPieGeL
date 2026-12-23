package be.vlaanderen.omgeving.spiegel.cache;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache.CacheKey;
import java.util.function.Supplier;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;

/**
 * Tests of the refresh-aware in-memory description cache (feature 048, ADR 0075): entries carry
 * their storage time and reloader for the background refresher, a fresh put clears a previous
 * refresh failure, the first failure of a stale episode sets the bound, and a cache without a
 * refresher serves exactly what it was given.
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
  void timestampsTheEntryAndRegistersTheReloader() {
    Supplier<Graph> reloader = () -> graph("new");
    clock.advanceSeconds(5);
    cache.put(KEY, graph("value"), reloader);

    InMemoryDescriptionCache.Entry entry = cache.entries().get(KEY);
    assertThat(entry.storedAtMillis()).isEqualTo(5000);
    assertThat(entry.reloader()).isSameAs(reloader);
    assertThat(entry.failedAtMillis()).isNull();
  }

  @Test
  void firstFailureSetsTheBoundAndAFreshPutClearsIt() {
    cache.put(KEY, graph("value"), () -> graph("new"));
    cache.markRefreshFailed(KEY, 1000);
    cache.markRefreshFailed(KEY, 2000);
    assertThat(cache.entries().get(KEY).failedAtMillis()).isEqualTo(1000);

    clock.advanceSeconds(3);
    cache.put(KEY, graph("fresh"), () -> graph("new"));
    assertThat(cache.entries().get(KEY).failedAtMillis()).isNull();
    assertThat(cache.entries().get(KEY).storedAtMillis()).isEqualTo(3000);
  }

  @Test
  void evictsAnEntry() {
    cache.put(KEY, graph("value"));
    cache.evict(KEY);
    assertThat(cache.get(KEY)).isEmpty();
  }
}
