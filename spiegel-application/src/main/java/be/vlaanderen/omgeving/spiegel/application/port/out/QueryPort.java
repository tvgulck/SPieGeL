package be.vlaanderen.omgeving.spiegel.application.port.out;

import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.time.Duration;

/**
 * Outbound port for running a caller's SPARQL query on a data source (feature 008, FR-SPARQL-01).
 * The query has already passed the query policy (ADR 0011) when it reaches this port; the port
 * enforces the data source's time-out and the maximum number of results (ADR 0011, decision 9) and
 * never rewrites the query. Implementations that can also deliver the result incrementally
 * implement {@link StreamingQueryPort} next to this interface (feature 081, NFR-PERF-03); this
 * interface itself stays unchanged, so existing implementations keep compiling.
 */
public interface QueryPort {

  /**
   * Runs a SPARQL query (SELECT, ASK, CONSTRUCT or DESCRIBE) on the data source.
   *
   * @param userContext the caller
   * @param query the query text, already policy-checked
   * @param timeout the data source's time-out
   * @param maxResults the maximum number of result rows or triples to return (NFR-OPS-02); SELECT
   *     and CONSTRUCT/DESCRIBE results are truncated at it
   * @return the result: the form, the ASK answer, the graph of a CONSTRUCT/DESCRIBE, or the rows of
   *     a SELECT
   */
  QueryResult execute(UserContext userContext, String query, Duration timeout, int maxResults);
}
