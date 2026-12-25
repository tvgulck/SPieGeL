package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpMethod;

/**
 * The effective SPARQL query of a request (feature 092, ADR 0120 decision 5): the body of a direct
 * {@code application/sparql-query} POST, otherwise the {@code query} parameter. A {@code null} or
 * blank effective query means the request is answered with the SPARQL service description and stays
 * default-facing; a non-blank one is a query result and resolves the caller's licence.
 *
 * <p>Both {@link LicenceResolver#isDefaultFacing} (through {@link LicenceLinkFilter}, before the
 * handler runs) and the SPARQL endpoint handler read the effective query through this helper. When
 * the direct POST body is read it is cached as a request attribute, so both read the same value and
 * the body is never consumed twice.
 */
public final class EffectiveQuery {

  /** The media type of a direct SPARQL query POST body (SPARQL 1.1 Protocol). */
  public static final String SPARQL_QUERY_MEDIA_TYPE = "application/sparql-query";

  /**
   * Request attribute caching the body of a direct {@code application/sparql-query} POST, so the
   * licence resolution and the query execution read the same string and the input stream is
   * consumed at most once.
   */
  public static final String BODY_ATTRIBUTE = EffectiveQuery.class.getName() + ".body";

  private EffectiveQuery() {}

  /**
   * The effective query of the request: the body on a direct {@code application/sparql-query} POST
   * (cached as a request attribute after the first read), otherwise the {@code query} parameter.
   * {@code null} when the request carries no query.
   */
  public static String of(HttpServletRequest request) throws IOException {
    if (HttpMethod.POST.matches(request.getMethod())) {
      String contentType = request.getContentType();
      if (contentType != null && contentType.startsWith(SPARQL_QUERY_MEDIA_TYPE)) {
        Object cached = request.getAttribute(BODY_ATTRIBUTE);
        if (cached instanceof String body) {
          return body;
        }
        String body = new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        request.setAttribute(BODY_ATTRIBUTE, body);
        return body;
      }
    }
    return request.getParameter("query");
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
