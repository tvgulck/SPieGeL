package be.vlaanderen.omgeving.spiegel.application.port.out;

import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;

/**
 * The result of a caller's SPARQL query, read incrementally (feature 081, NFR-PERF-03): the rows of
 * a SELECT or the triples of a CONSTRUCT/DESCRIBE become available one at a time, so a caller can
 * pass them on as they arrive from the data source instead of waiting for the whole result to be
 * materialised. The data source's time-out and the maximum number of results keep holding while
 * reading: the stream stops at the ceiling and reports through {@link #truncated()} whether more
 * results were available.
 *
 * <p>The stream is pulled by one caller, in order, and must be {@linkplain #close() closed} when
 * reading stops early. A failure of the data source surfaces as the typed exceptions of the shared
 * contract ({@code SourceException}, {@code SourceTimeoutException}), also in the middle of the
 * stream, after earlier results were already delivered.
 */
public interface QueryResultStream extends AutoCloseable {

  /** The query form this stream answers. */
  QueryResult.Form form();

  /**
   * The result variables of a SELECT, known before the first row is read; empty for the other
   * forms.
   */
  List<String> variables();

  /** The answer of an ASK; {@code false} for the other forms. */
  boolean askResult();

  /**
   * Whether another result is available: the next row of a SELECT, the next triple of a
   * CONSTRUCT/DESCRIBE, always {@code false} for an ASK. Once the maximum number of results is
   * reached this returns {@code false} and {@link #truncated()} reports whether the store had more.
   */
  boolean hasNext();

  /**
   * The next row of a SELECT, as variable name to RDF term; variables without a binding are absent.
   *
   * @throws IllegalStateException when the form is not SELECT
   * @throws java.util.NoSuchElementException when {@link #hasNext()} is {@code false}
   */
  Map<String, RDFTerm> nextRow();

  /**
   * The next triple of a CONSTRUCT or DESCRIBE.
   *
   * @throws IllegalStateException when the form is not CONSTRUCT or DESCRIBE
   * @throws java.util.NoSuchElementException when {@link #hasNext()} is {@code false}
   */
  Triple nextTriple();

  /**
   * Whether the maximum number of results cut the stream short. Only meaningful once {@link
   * #hasNext()} has returned {@code false}: {@code true} when more results were available at the
   * ceiling, {@code false} when the result ended at or below it.
   */
  boolean truncated();

  /** Releases the stream and the underlying query execution. Idempotent. */
  @Override
  void close();
}
