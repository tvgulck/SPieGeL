package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpMethod;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

/**
 * The effective SPARQL query of a request (feature 092, ADR 0120 decision 5): the body of a direct
 * {@code application/sparql-query} POST, otherwise the {@code query} parameter. A {@code null} or
 * blank effective query means the request is answered with the SPARQL service description and stays
 * default-facing; a non-blank one is a query result and resolves the caller's licence.
 *
 * <p>Both {@link LicenceResolver#isDefaultFacing} (through {@link LicenceLinkFilter}, when the
 * response is about to be committed) and the SPARQL endpoint handler read the effective query
 * through this helper. The outcome of the first direct-POST body read — the body or the failure —
 * is cached as a request attribute, so both read the same value and the one-shot input stream is
 * never consumed twice: a retry after a mid-body or terminal failure receives the same failure,
 * never an EOF or partial suffix that could turn a failed non-blank query into a blank one.
 */
public final class EffectiveQuery {

  /** The media type of a direct SPARQL query POST body (SPARQL 1.1 Protocol). */
  public static final String SPARQL_QUERY_MEDIA_TYPE = "application/sparql-query";

  /** The parsed media type of a direct SPARQL query POST body. */
  private static final MediaType SPARQL_QUERY = MediaType.parseMediaType(SPARQL_QUERY_MEDIA_TYPE);

  /**
   * Request attribute caching the body of a direct {@code application/sparql-query} POST, so the
   * licence resolution and the query execution read the same string and the input stream is
   * consumed at most once.
   */
  public static final String BODY_ATTRIBUTE = EffectiveQuery.class.getName() + ".body";

  /**
   * Request attribute caching the {@link IOException} of a failed first direct-POST body read, so
   * every later caller receives the same failure without rereading the consumed one-shot stream.
   */
  public static final String FAILURE_ATTRIBUTE = EffectiveQuery.class.getName() + ".failure";

  private EffectiveQuery() {}

  /**
   * The effective query of the request: the body on a direct {@code application/sparql-query} POST
   * (the outcome of the first read cached as a request attribute), otherwise the {@code query}
   * parameter. {@code null} when the request carries no query.
   *
   * @throws IOException the cached failure when the first body read failed
   */
  public static String of(HttpServletRequest request) throws IOException {
    if (HttpMethod.POST.matches(request.getMethod())) {
      if (isSparqlQueryContentType(request.getContentType())) {
        Object cached = request.getAttribute(BODY_ATTRIBUTE);
        if (cached instanceof String body) {
          return body;
        }
        Object failure = request.getAttribute(FAILURE_ATTRIBUTE);
        if (failure instanceof IOException io) {
          // The first read failed: every later caller gets the same failure, without rereading
          // the consumed one-shot stream.
          throw io;
        }
        try {
          String body = new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
          request.setAttribute(BODY_ATTRIBUTE, body);
          return body;
        } catch (IOException e) {
          // Cache the outcome of the first attempt — body or failure — so a mid-body or terminal
          // failure is never retried against the consumed stream.
          request.setAttribute(FAILURE_ATTRIBUTE, e);
          throw e;
        }
      }
    }
    return request.getParameter("query");
  }

  /**
   * Whether the {@code Content-Type} header is that of a direct {@code application/sparql-query}
   * POST (SPARQL 1.1 Protocol): the type and subtype compared case-insensitively, parameters such
   * as {@code charset} ignored. A lookalike such as {@code application/sparql-queryx} or an
   * unparseable header does not count, so the request falls back to the {@code query} parameter.
   */
  private static boolean isSparqlQueryContentType(String contentType) {
    if (contentType == null) {
      return false;
    }
    try {
      return SPARQL_QUERY.equalsTypeAndSubtype(MediaType.parseMediaType(contentType));
    } catch (InvalidMediaTypeException e) {
      return false;
    }
  }

  /**
   * Whether the request carries no effective query ({@code null} or blank), i.e. the SPARQL
   * endpoint answers the service description and the request is default-facing (ADR 0120, decision
   * 5).
   */
  public static boolean isBlank(HttpServletRequest request) throws IOException {
    String query = of(request);
    return query == null || query.isBlank();
  }
}
