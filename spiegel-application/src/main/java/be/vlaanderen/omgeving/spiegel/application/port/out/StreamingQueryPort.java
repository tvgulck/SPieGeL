package be.vlaanderen.omgeving.spiegel.application.port.out;

import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.time.Duration;

/**
 * A {@link QueryPort} that can also deliver a query's result incrementally (feature 081,
 * NFR-PERF-03). This is a separate contract next to {@link QueryPort}, not a change to it: existing
 * implementations keep compiling and keep behaving exactly as before, and a caller that can work
 * with a stream checks for this interface while others keep using {@link QueryPort#execute}.
 */
public interface StreamingQueryPort extends QueryPort {

  /**
   * Runs a SPARQL query (SELECT, ASK, CONSTRUCT or DESCRIBE) on the data source and returns its
   * result as a {@link QueryResultStream}, to be read incrementally. The query text has passed the
   * query policy (ADR 0011) when it reaches this port; the time-out and the maximum number of
   * results are the same bounds {@link QueryPort#execute} enforces, and they keep holding while the
   * stream is read: reading stops at the ceiling and the stream reports through {@link
   * QueryResultStream#truncated()} whether more results were available. An ASK is answered eagerly,
   * there is nothing to stream.
   *
   * @param userContext the caller
   * @param query the query text, already policy-checked
   * @param timeout the data source's time-out
   * @param maxResults the maximum number of result rows or triples to deliver (NFR-OPS-02)
   * @return the result stream; the caller must {@linkplain QueryResultStream#close() close} it
   * @throws be.vlaanderen.omgeving.spiegel.model.exception.SourceException when the data source
   *     fails before the first result
   * @throws be.vlaanderen.omgeving.spiegel.model.exception.SourceTimeoutException when the data
   *     source does not answer within the time-out
   */
  QueryResultStream executeStreaming(
      UserContext userContext, String query, Duration timeout, int maxResults);
}
