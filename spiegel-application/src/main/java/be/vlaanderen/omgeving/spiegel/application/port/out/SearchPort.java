package be.vlaanderen.omgeving.spiegel.application.port.out;

import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.time.Duration;
import java.util.List;

/**
 * Outbound port for keyword search on a data source (FR-SRCH-01, feature 035). The data source's
 * own full-text index is used behind the port: a SPARQL store runs a configured query template with
 * a {@code {query}} placeholder (the default uses the Virtuoso full-text predicate {@code
 * bif:contains} on labels), so another store kind can implement the port with its own full-text
 * mechanism. The port searches the data source only; it never fetches from the web.
 */
public interface SearchPort {

  /**
   * Finds the resources whose labels match the keyword, through the data source's own full-text
   * index.
   *
   * @param userContext the caller; the search endpoint searches at the public access level
   * @param keyword the caller's keyword; the adapter escapes it into the store's own query, so a
   *     keyword cannot alter the query's structure
   * @param timeout the data source's time-out
   * @param maxResults the maximum number of hits to return; the caller bounds it
   * @return the matching resources (URI + label), at most {@code maxResults}
   */
  List<SearchHit> search(UserContext userContext, String keyword, Duration timeout, int maxResults);
}
