package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetDescriptionHandler;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Unit tests for the default-facing classification of {@link LicenceResolver#isDefaultFacing}
 * (feature 092, ADR 0120 decision 5). The SPARQL branch reads the effective query through {@link
 * EffectiveQuery} — the body of a direct {@code application/sparql-query} POST, otherwise the
 * {@code query} parameter — and classifies a {@code null} or blank effective query as
 * default-facing (the service description), a non-blank one as a query result. This pins the
 * classification itself, independent of how any handler composes its response headers.
 */
class LicenceResolverTest {

  private static final String QUERY = "ASK { ?s ?p ?o }";

  private final TenantConfiguration tenant =
      new TenantConfiguration(
          "example",
          URI.create("https://data.example.org"),
          "data.example.org",
          null,
          List.of(
              new EndpointConfiguration(
                  EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null),
              new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
              new EndpointConfiguration(
                  EndpointConfiguration.Kind.DOCUMENT, "/doc/{concept}/{id}", null, 0, null)));

  private static MockHttpServletRequest request(String method, String uri) {
    return new MockHttpServletRequest(method, uri);
  }

  private static MockHttpServletRequest directPost(String body) {
    MockHttpServletRequest request = request("POST", "/sparql");
    request.setContentType(EffectiveQuery.SPARQL_QUERY_MEDIA_TYPE);
    request.setContent(body.getBytes(StandardCharsets.UTF_8));
    return request;
  }

  @Test
  void theDatasetDescriptionIsDefaultFacing() throws Exception {
    assertThat(
            LicenceResolver.isDefaultFacing(request("GET", DatasetDescriptionHandler.PATH), tenant))
        .isTrue();
  }

  @Test
  void theFrontPageIsDefaultFacing() throws Exception {
    assertThat(LicenceResolver.isDefaultFacing(request("GET", "/"), tenant)).isTrue();
  }

  @Test
  void anotherEndpointPathIsNotDefaultFacing() throws Exception {
    assertThat(LicenceResolver.isDefaultFacing(request("GET", "/doc/organisatie/42"), tenant))
        .isFalse();
  }

  @Test
  void sparqlWithoutAQueryIsDefaultFacing() throws Exception {
    assertThat(LicenceResolver.isDefaultFacing(request("GET", "/sparql"), tenant)).isTrue();
  }

  @Test
  void sparqlWithABlankQueryParameterIsDefaultFacing() throws Exception {
    MockHttpServletRequest request = request("GET", "/sparql");
    request.setParameter("query", "  ");
    assertThat(LicenceResolver.isDefaultFacing(request, tenant)).isTrue();
  }

  @Test
  void sparqlWithAnEmptyQueryParameterIsDefaultFacing() throws Exception {
    MockHttpServletRequest request = request("GET", "/sparql");
    request.setParameter("query", "");
    assertThat(LicenceResolver.isDefaultFacing(request, tenant)).isTrue();
  }

  @Test
  void sparqlWithAQueryParameterIsNotDefaultFacing() throws Exception {
    MockHttpServletRequest request = request("GET", "/sparql");
    request.setParameter("query", QUERY);
    assertThat(LicenceResolver.isDefaultFacing(request, tenant)).isFalse();
  }

  @Test
  void sparqlDirectPostWithABodyIsNotDefaultFacing() throws Exception {
    // The classification the licence filter makes before the handler runs: a direct POST body is
    // a query result, not the service description.
    assertThat(LicenceResolver.isDefaultFacing(directPost(QUERY), tenant)).isFalse();
  }

  @Test
  void sparqlDirectPostWithABlankBodyIsDefaultFacing() throws Exception {
    assertThat(LicenceResolver.isDefaultFacing(directPost(""), tenant)).isTrue();
    assertThat(LicenceResolver.isDefaultFacing(directPost("  \n"), tenant)).isTrue();
  }

  @Test
  void sparqlDirectPostBodyTakesPrecedenceOverTheQueryParameter() throws Exception {
    MockHttpServletRequest request = directPost(QUERY);
    request.setParameter("query", "");
    assertThat(LicenceResolver.isDefaultFacing(request, tenant)).isFalse();
  }

  @Test
  void sparqlFormPostWithAQueryParameterIsNotDefaultFacing() throws Exception {
    MockHttpServletRequest request = request("POST", "/sparql");
    request.setContentType("application/x-www-form-urlencoded");
    request.setParameter("query", QUERY);
    assertThat(LicenceResolver.isDefaultFacing(request, tenant)).isFalse();
  }

  @Test
  void sparqlFormPostWithoutAQueryParameterIsDefaultFacing() throws Exception {
    MockHttpServletRequest request = request("POST", "/sparql");
    request.setContentType("application/x-www-form-urlencoded");
    assertThat(LicenceResolver.isDefaultFacing(request, tenant)).isTrue();
  }

  @Test
  void theClassificationReadsTheSameBodyTheHandlerWillRead() throws Exception {
    // The filter classifies first and the handler reads the query afterwards; the cached body
    // attribute lets both see the same string without consuming the input stream twice.
    MockHttpServletRequest request = directPost(QUERY);
    assertThat(LicenceResolver.isDefaultFacing(request, tenant)).isFalse();
    assertThat(EffectiveQuery.of(request)).isEqualTo(QUERY);
    assertThat(LicenceResolver.isDefaultFacing(request, tenant)).isFalse();
  }
}
