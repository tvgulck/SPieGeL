package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import java.time.Duration;

/**
 * The binding of one configured data source for the web adapter (feature 008): the port that runs
 * caller's queries on it (FR-SPARQL-01), its time-out, and the maximum number of results per query
 * (ADR 0011, decision 9; NFR-OPS-02).
 *
 * @param queryPort the port that runs caller's queries on the data source
 * @param timeout the data source's time-out per query
 * @param maxResults the maximum number of results per query
 * @param credentialKeysByLevel per-access-level credential keys of the data source (FR-AC-03):
 *     access level name (uppercase) to a key in the platform's secret store; empty when the data
 *     source has only the default {@code credential-key}
 */
public record DataSourceBinding(
    QueryPort queryPort,
    Duration timeout,
    int maxResults,
    java.util.Map<String, String> credentialKeysByLevel) {

  public DataSourceBinding(QueryPort queryPort, Duration timeout, int maxResults) {
    this(queryPort, timeout, maxResults, java.util.Map.of());
  }
}
