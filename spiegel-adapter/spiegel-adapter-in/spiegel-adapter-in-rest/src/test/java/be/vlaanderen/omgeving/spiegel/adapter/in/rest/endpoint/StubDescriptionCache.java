package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.commons.rdf.api.Graph;

/**
 * In-memory stub of the {@link DescriptionCache} port for tests: a {@link ConcurrentHashMap}, with
 * {@link #clear()} and {@link #size()} to inspect and reset it between tests.
 */
public class StubDescriptionCache implements DescriptionCache {

  private final Map<CacheKey, Graph> descriptions = new ConcurrentHashMap<>();

  @Override
  public Optional<Graph> get(CacheKey key) {
    return Optional.ofNullable(descriptions.get(key));
  }

  @Override
  public void put(CacheKey key, Graph description) {
    descriptions.put(key, description);
  }

  /** Empties the cache, as a restart of the deployment would. */
  public void clear() {
    descriptions.clear();
  }

  /** The number of cached descriptions. */
  public int size() {
    return descriptions.size();
  }
}
