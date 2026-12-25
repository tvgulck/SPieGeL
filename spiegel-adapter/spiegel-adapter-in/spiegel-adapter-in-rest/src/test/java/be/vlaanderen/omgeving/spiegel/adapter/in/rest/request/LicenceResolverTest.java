package be.vlaanderen.omgeving.spiegel.adapter.in.rest.request;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DatasetDescriptionHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.DocumentEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.PageEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint.SparqlEndpointHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.HtmlErrorPages;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Unit tests for {@link LicenceResolver#isDefaultFacing} (feature 092, ADR 0120 decision 5). The
 * decision reads the handler the DispatcherServlet selected — {@link
 * HandlerMapping#BEST_MATCHING_HANDLER_ATTRIBUTE}, unwrapped from its {@link HandlerMethod} — and
 * the status of the response being committed. Error responses (status 400 or higher) and redirects
 * (301, 302, 303, 307, 308) are never default-facing, whatever handler was selected; successful
 * responses keep the tenant default exactly for the dataset description, the front page and the
 * SPARQL service description (a null or blank effective query, where a direct POST body takes
 * precedence over the query parameter). {@code 304 Not Modified} is not a redirect and keeps the
 * handler-based classification. Every other selected handler, and a response without a selected
 * handler, carries the resolved licence. The HTML error footer reads the same resolved licence
 * through {@link HtmlErrorPages#licenceOf}, so footer and corrected Link header agree.
 */
class LicenceResolverTest {

  private static final URI DEFAULT = URI.create("https://example.org/licence-default");
  private static final URI INTERNAL = URI.create("https://example.org/licence-internal");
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

  private final PageEndpointHandler page =
      new PageEndpointHandler(tenant, tenant.endpoints().get(1), null, null);
  private final SparqlEndpointHandler sparql =
      new SparqlEndpointHandler(tenant, tenant.endpoints().get(0), null, null);
  private final DatasetDescriptionHandler description = new DatasetDescriptionHandler(tenant, null);
  private final DocumentEndpointHandler document =
      new DocumentEndpointHandler(
          tenant, tenant.endpoints().get(2), null, null, null, null, null, null);

  private static MockHttpServletRequest request(String method, String uri) {
    return new MockHttpServletRequest(method, uri);
  }

  private static MockHttpServletResponse response(int status) {
    MockHttpServletResponse response = new MockHttpServletResponse();
    response.setStatus(status);
    return response;
  }

  private static MockHttpServletRequest selected(MockHttpServletRequest request, Object handler)
      throws Exception {
    Method method =
        switch (handler) {
          case PageEndpointHandler h ->
              PageEndpointHandler.class.getMethod("serve", HttpServletRequest.class);
          case SparqlEndpointHandler h ->
              SparqlEndpointHandler.class.getMethod("handle", HttpServletRequest.class);
          case DatasetDescriptionHandler h ->
              DatasetDescriptionHandler.class.getMethod("describe", HttpServletRequest.class);
          case DocumentEndpointHandler h ->
              DocumentEndpointHandler.class.getMethod(
                  "describe", Map.class, HttpServletRequest.class);
          default -> throw new IllegalArgumentException("unsupported handler " + handler);
        };
    request.setAttribute(
        HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, new HandlerMethod(handler, method));
    return request;
  }

  @Test
  void frontPageSuccessKeepsDefault() throws Exception {
    assertThat(LicenceResolver.isDefaultFacing(selected(request("GET", "/"), page), response(200)))
        .isTrue();
  }

  @Test
  void frontPageErrorUsesResolvedLicence() throws Exception {
    // HIGH1: the selected handler is the front page, but the response is a 406 — error pages carry
    // the resolved licence, not the default the pre-handler classification preserved.
    assertThat(LicenceResolver.isDefaultFacing(selected(request("GET", "/"), page), response(406)))
        .isFalse();
  }

  @Test
  void datasetDescriptionSuccessKeepsDefault() throws Exception {
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", DatasetDescriptionHandler.PATH), description),
                response(200)))
        .isTrue();
  }

  @Test
  void datasetDescriptionErrorUsesResolvedLicence() throws Exception {
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", DatasetDescriptionHandler.PATH), description),
                response(406)))
        .isFalse();
  }

  @Test
  void sparqlServiceDescriptionKeepsDefault() throws Exception {
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", "/sparql"), sparql), response(200)))
        .isTrue();
  }

  @Test
  void sparqlQueryResultUsesResolvedLicence() throws Exception {
    MockHttpServletRequest request = selected(request("GET", "/sparql"), sparql);
    request.setParameter("query", QUERY);
    assertThat(LicenceResolver.isDefaultFacing(request, response(200))).isFalse();
  }

  @Test
  void sparqlServiceDescriptionErrorUsesResolvedLicence() throws Exception {
    // HIGH1: no query, so the handler is the service description — but the 406 error answer carries
    // the resolved licence.
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", "/sparql"), sparql), response(406)))
        .isFalse();
  }

  @Test
  void sparqlDirectPostBlankBodyStaysDefaultFacingDespiteQueryParameter() throws Exception {
    // The direct POST body is authoritative even when blank: the effective query stays blank (the
    // service description) and the non-blank query parameter does not replace it.
    MockHttpServletRequest request = selected(request("POST", "/sparql"), sparql);
    request.setContentType(EffectiveQuery.SPARQL_QUERY_MEDIA_TYPE);
    request.setContent("  ".getBytes(StandardCharsets.UTF_8));
    request.setParameter("query", QUERY);
    assertThat(LicenceResolver.isDefaultFacing(request, response(200))).isTrue();
  }

  @Test
  void sparqlDirectPostBodyUsesResolvedLicence() throws Exception {
    MockHttpServletRequest request = selected(request("POST", "/sparql"), sparql);
    request.setContentType(EffectiveQuery.SPARQL_QUERY_MEDIA_TYPE);
    request.setContent(QUERY.getBytes(StandardCharsets.UTF_8));
    assertThat(LicenceResolver.isDefaultFacing(request, response(200))).isFalse();
  }

  @Test
  void documentSuccessUsesResolvedLicence() throws Exception {
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", "/doc/organisatie/42"), document), response(200)))
        .isFalse();
  }

  @Test
  void noSelectedHandlerUsesResolvedLicence() throws Exception {
    assertThat(LicenceResolver.isDefaultFacing(request("GET", "/nope"), response(200))).isFalse();
    assertThat(LicenceResolver.isDefaultFacing(request("GET", "/nope"), response(500))).isFalse();
  }

  @Test
  void statusBoundarySeparatesSuccessFromError() throws Exception {
    assertThat(LicenceResolver.isDefaultFacing(selected(request("GET", "/"), page), response(399)))
        .isTrue();
    assertThat(LicenceResolver.isDefaultFacing(selected(request("GET", "/"), page), response(400)))
        .isFalse();
  }

  @Test
  void redirectStatusUsesResolvedLicence() throws Exception {
    // ADR 0120, decision 5 lists redirects among the level-resolved responses, whatever handler
    // issued them — including a default-facing one.
    assertThat(LicenceResolver.isDefaultFacing(selected(request("GET", "/"), page), response(301)))
        .isFalse();
    assertThat(LicenceResolver.isDefaultFacing(selected(request("GET", "/"), page), response(302)))
        .isFalse();
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", "/sparql"), sparql), response(303)))
        .isFalse();
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", DatasetDescriptionHandler.PATH), description),
                response(307)))
        .isFalse();
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", DatasetDescriptionHandler.PATH), description),
                response(308)))
        .isFalse();
  }

  @Test
  void notModifiedIsNotARedirectAndKeepsTheHandlerClassification() throws Exception {
    // A 304 revalidates the same representation instead of pointing elsewhere, so a default-facing
    // resource keeps the default on its entity-tag answers (ADR 0120: the dataset description
    // keeps its level-independent weak ETag), and any other handler still resolves.
    assertThat(LicenceResolver.isDefaultFacing(selected(request("GET", "/"), page), response(304)))
        .isTrue();
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", DatasetDescriptionHandler.PATH), description),
                response(304)))
        .isTrue();
    assertThat(
            LicenceResolver.isDefaultFacing(
                selected(request("GET", "/doc/x/y"), document), response(304)))
        .isFalse();
  }

  @Test
  void rawHandlerAttributeIsClassifiedDirectly() throws Exception {
    // Handlers that are not a HandlerMethod (Spring's automatic OPTIONS handler, pre-flight
    // handlers) are returned as they are and are not default-facing; a raw default-facing handler
    // object is still recognised.
    MockHttpServletRequest raw = request("GET", "/");
    raw.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, page);
    assertThat(LicenceResolver.isDefaultFacing(raw, response(200))).isTrue();

    MockHttpServletRequest other = request("GET", "/");
    other.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, new Object());
    assertThat(LicenceResolver.isDefaultFacing(other, response(200))).isFalse();
  }

  @Test
  void errorFooterAndCorrectedLinkUseTheSameResolvedLicence() {
    // The HTML error footer reads the resolved licence through HtmlErrorPages.licenceOf; the filter
    // corrects the Link header to the same value on error statuses, so footer and header agree.
    MockHttpServletRequest request = request("GET", "/");
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenantWithOverride());
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    assertThat(HtmlErrorPages.licenceOf(request)).isEqualTo(INTERNAL.toString());
    assertThat(LicenceResolver.licenceOf(request)).isEqualTo(INTERNAL.toString());
  }

  private static TenantConfiguration tenantWithOverride() {
    URI defaultLicence = DEFAULT;
    Map<String, URI> licencePerLevel = Map.of("INTERNAL", INTERNAL);
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        null,
        null,
        List.of(
            new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
            new EndpointConfiguration(
                EndpointConfiguration.Kind.DOCUMENT,
                "/doc/{concept}/{id}",
                null,
                0,
                "{base}/id/{concept}/{id}")),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of(),
        new TenantConfiguration.DatasetMetadata(
            "Example domain", null, null, defaultLicence, null, null, null, null),
        "store",
        Map.of(),
        List.of("nl"),
        List.of(),
        List.of(),
        List.of(),
        null,
        null,
        List.of(),
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        licencePerLevel);
  }
}
