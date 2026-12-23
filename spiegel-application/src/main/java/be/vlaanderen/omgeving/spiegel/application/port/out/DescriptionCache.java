package be.vlaanderen.omgeving.spiegel.application.port.out;

import java.util.Optional;
import java.util.function.Supplier;
import org.apache.commons.rdf.api.Graph;

/**
 * Outbound port for the description cache (ADR 0020). The cache holds descriptions (RDF graphs),
 * never their serialisation. The key holds tenant, endpoint, the resource's namespace/pad/localid,
 * profile and access level; media type is not part of the key.
 */
public interface DescriptionCache {

  /**
   * The key of a cached description (ADR 0020, amended 2026-12-17: includes the endpoint).
   *
   * @param tenantId the tenant that serves the resource
   * @param endpointKey the endpoint that describes the resource (opaque key, e.g. {@code
   *     tenantId:path})
   * @param namespace the resource URI's scheme and host
   * @param pad the resource URI's path without the last segment
   * @param localid the resource URI's last path segment, with query and fragment if any
   * @param profile the profile name
   * @param accessLevel the caller's access level
   */
  record CacheKey(
      String tenantId,
      String endpointKey,
      String namespace,
      String pad,
      String localid,
      String profile,
      String accessLevel) {}

  /**
   * Returns the cached description, if present and still valid for the current versions.
   *
   * @param key the cache key
   * @return the cached immutable graph, or empty
   */
  Optional<Graph> get(CacheKey key);

  /**
   * Stores a description as an immutable graph.
   *
   * @param key the cache key
   * @param description the description; must not be modified afterwards
   */
  void put(CacheKey key, Graph description);

  /**
   * Stores a description as an immutable graph and registers the {@code reloader} that fetches it
   * again (NFR-PERF-02, feature 048, ADR 0075). A cache with background refresh uses the reloader
   * to reload the entry before it expires, so a request hits a fresh entry and never waits for the
   * store; a cache without background refresh ignores the reloader and behaves exactly as with
   * {@link #put(CacheKey, Graph)} — this default method is that no-op, so existing implementations
   * keep working unchanged.
   *
   * @param key the cache key
   * @param description the description; must not be modified afterwards
   * @param reloader fetches the description again with the same resource, profile and user context
   *     as the request that filled the entry; may throw the use case's exceptions
   */
  default void put(CacheKey key, Graph description, Supplier<Graph> reloader) {
    put(key, description);
  }
}
