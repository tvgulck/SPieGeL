package be.vlaanderen.omgeving.spiegel.application.service;

import be.vlaanderen.omgeving.spiegel.application.port.out.SearchHit;
import be.vlaanderen.omgeving.spiegel.application.port.out.SearchPort;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cross-source keyword search (FR-SRCH-02, feature 054, ADR 0082): one search request queries
 * several configured data sources through their own {@link SearchPort} and merges the results,
 * instead of only the tenant's default source (feature 035, ADR 0062). The fan-out lives here, in
 * the application core, so the web handler stays a caller of one search abstraction and no
 * full-text mechanism leaks into the web layer.
 *
 * <p>The merge is bounded and deterministic:
 *
 * <ul>
 *   <li>sources are queried in configuration order and their hits are appended in that order;
 *   <li>hits are deduplicated by resource IRI — the first occurrence wins, so an earlier source
 *       keeps its label when a later source returns the same resource;
 *   <li>the merged list stops at {@code maxResults} hits; each source is asked for at most the hits
 *       still missing, capped by its own ceiling;
 *   <li>each source is queried with its own time-out; a source that fails or times out is
 *       <strong>skipped</strong> — reported to the {@link FailureListener} (metered and logged by
 *       the adapter that wires the service) — rather than failing the whole request. The request
 *       fails only when every source failed.
 * </ul>
 *
 * With an empty source list the service returns an empty result and never fails; a tenant that
 * configures no sources keeps the single-source behaviour of feature 035 untouched.
 */
public class CrossSourceSearchService {

  /**
   * One named data source to search.
   *
   * @param name the configured data-source name, used in logs and meters
   * @param port the source's own search port (its own full-text index, behind the port)
   * @param timeout the source's own time-out per query
   * @param maxResults the source's own ceiling on the hits it contributes per query
   */
  public record Source(String name, SearchPort port, Duration timeout, int maxResults) {}

  /**
   * The merged outcome of one keyword over all sources.
   *
   * @param hits the merged, deduplicated hits, at most the configured maximum, in source order
   * @param sourceCount the number of configured sources that were tried
   * @param failedSources the names of the sources that failed or timed out and were skipped
   */
  public record Result(List<SearchHit> hits, int sourceCount, List<String> failedSources) {

    /** Whether every source failed, so the search as a whole could not be completed. */
    public boolean allFailed() {
      return sourceCount > 0 && failedSources.size() >= sourceCount;
    }
  }

  /**
   * Listener for a source that failed or timed out and was skipped. The adapter that wires the
   * service implements it with its own metering and logging; the application core stays
   * framework-free.
   */
  @FunctionalInterface
  public interface FailureListener {

    /**
     * Called once per skipped source, with the source's configured name and the failure.
     *
     * @param sourceName the configured name of the failed source
     * @param failure the failure that made the source be skipped
     */
    void onSourceFailure(String sourceName, RuntimeException failure);
  }

  private final List<Source> sources;
  private final int maxResults;
  private final FailureListener failureListener;

  /**
   * @param sources the data sources to search, in configuration order
   * @param maxResults the maximum number of merged hits, between 1 and 10000
   * @param failureListener notified of every skipped source; a no-op when {@code null}
   */
  public CrossSourceSearchService(
      List<Source> sources, int maxResults, FailureListener failureListener) {
    this.sources = sources == null ? List.of() : List.copyOf(sources);
    if (maxResults < 1 || maxResults > 10000) {
      throw new IllegalArgumentException(
          "cross-source search maxResults must be between 1 and 10000: " + maxResults);
    }
    this.maxResults = maxResults;
    this.failureListener = failureListener != null ? failureListener : (name, failure) -> {};
  }

  /** The configured sources, in configuration order. */
  public List<Source> sources() {
    return sources;
  }

  /** The maximum number of merged hits. */
  public int maxResults() {
    return maxResults;
  }

  /**
   * Searches every configured source with the keyword and merges the hits: deduplicated by resource
   * IRI (the first occurrence wins), in source order, at most {@code maxResults}. Each source is
   * queried with its own time-out and asked for at most the hits still missing, capped by its own
   * ceiling. A source that fails or times out is skipped and reported to the failure listener; the
   * others still contribute.
   *
   * @param userContext the caller; the search endpoint searches at the public access level
   * @param keyword the caller's keyword; each port escapes it into its own query
   * @return the merged outcome: the hits, how many sources were tried, and which ones were skipped
   */
  public Result search(UserContext userContext, String keyword) {
    Map<String, SearchHit> mergedByUri = new LinkedHashMap<>();
    List<String> failedSources = new ArrayList<>();
    for (Source source : sources) {
      if (mergedByUri.size() >= maxResults) {
        break;
      }
      try {
        int remaining = maxResults - mergedByUri.size();
        List<SearchHit> hits =
            source
                .port()
                .search(
                    userContext,
                    keyword,
                    source.timeout(),
                    Math.min(source.maxResults(), remaining));
        for (SearchHit hit : hits) {
          if (mergedByUri.size() >= maxResults) {
            break;
          }
          mergedByUri.putIfAbsent(hit.uri(), hit);
        }
      } catch (RuntimeException e) {
        // A failed or timed-out source is skipped, not fatal: the request still answers with
        // the hits of the sources that did answer (ADR 0082).
        failedSources.add(source.name());
        failureListener.onSourceFailure(source.name(), e);
      }
    }
    return new Result(
        List.copyOf(mergedByUri.values()), sources.size(), List.copyOf(failedSources));
  }
}
