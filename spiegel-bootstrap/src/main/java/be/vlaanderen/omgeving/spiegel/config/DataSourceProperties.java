package be.vlaanderen.omgeving.spiegel.config;

import java.net.URI;
import java.time.Duration;

/**
 * A read-only data source, declared once under {@code spiegel.data-sources} and shared between
 * tenants.
 *
 * @param kind the kind of store; only {@code sparql} is supported in feature 001
 * @param url the URL of the data source, for example a SPARQL endpoint
 * @param credentialKey key of the read-only credentials in the platform's secret store (ADR 0028,
 *     decision 6); never the secret itself
 * @param timeout time-out per query; defaults to 10 seconds (spec 001, AC-5.5)
 */
public record DataSourceProperties(String kind, URI url, String credentialKey, Duration timeout) {

  public DataSourceProperties {
    if (timeout == null) {
      timeout = Duration.ofSeconds(10);
    }
  }
}
