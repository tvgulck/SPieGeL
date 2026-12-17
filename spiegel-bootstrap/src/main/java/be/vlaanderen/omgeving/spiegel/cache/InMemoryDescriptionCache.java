package be.vlaanderen.omgeving.spiegel.cache;

import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;

/**
 * In-memory implementation of the {@link DescriptionCache} port (ADR 0020, decisions 2 and 3): a
 * {@link ConcurrentHashMap} keyed by the {@link CacheKey}, bound to one deployment — the boot id
 * it is created with. Entries never outlive the JVM and never cross a restart, so a new boot
 * always starts with an empty cache and its own entity tags.
 *
 * <p>The cache holds descriptions (RDF graphs), never their serialisation; the media type is not
 * part of the key and is applied after the cache, when the response is rendered (ADR 0020, decision
 * 1).
 */
public class InMemoryDescriptionCache implements DescriptionCache {

  private final String bootId;
  private final ConcurrentMap<CacheKey, Graph> descriptions = new ConcurrentHashMap<>();

  /**
   * Creates the cache of one boot of the application.
   *
   * @param bootId the id of this boot; also the per-boot data version of the entity tags
   */
  public InMemoryDescriptionCache(String bootId) {
    this.bootId = Objects.requireNonNull(bootId, "bootId");
  }

  /** The id of the boot this cache is bound to (ADR 0020, decision 3). */
  public String bootId() {
    return bootId;
  }

  @Override
  public Optional<Graph> get(CacheKey key) {
    return Optional.ofNullable(descriptions.get(key));
  }

  @Override
  public void put(CacheKey key, Graph description) {
    // The cached description is immutable (ADR 0020, decision 2): store a copy, so a later
    // change to the caller's graph cannot corrupt the cache.
    descriptions.put(key, copyOf(description));
  }

  /** Copies a graph into a fresh graph; blank node identity is preserved within the copy. */
  private static Graph copyOf(Graph description) {
    SimpleRDF rdf = new SimpleRDF();
    Graph copy = rdf.createGraph();
    description.iterate().forEach(copy::add);
    return copy;
  }
}
