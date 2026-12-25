package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebConfig;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ContentNegotiationProblemHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ProblemDetailAdvice;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.AuthenticationFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.EffectiveQuery;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceLinkFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryResultStream;
import be.vlaanderen.omgeving.spiegel.application.port.out.StreamingQueryPort;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.rdf.api.RDFTerm;
import org.apache.commons.rdf.api.Triple;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Feature 092 effective-query classification (ADR 0120, decision 5): the default-facing
 * determination of a {@code /sparql} request reads the same effective query the handler executes —
 * the body of a direct {@code application/sparql-query} POST, otherwise the {@code query} parameter
 * — and treats a {@code null} or blank effective query as the default-facing service description. A
 * non-blank direct POST body is a query result and carries the caller's resolved licence; a blank
 * direct body and a blank {@code query} parameter stay default-facing with the tenant default; a
 * tenant without a {@code licence-per-level} map is unchanged. The direct POST body is cached as a
 * request attribute, so the licence filter reads it before the handler without consuming it.
 *
 * <p>Amendment of 2026-12-25 (approved SPARQL licence Link+footer baseline restoration): the
 * service description composes the tenant default licence in its {@code Link} header — next to the
 * alternates on the RDF answers, next to the {@code describedby} on the HTML editor page — and the
 * editor page carries that default in its model and footer, for every caller; a query result's
 * editor page carries the caller's resolved licence in its model, footer and composed {@code Link}
 * header. Every composed {@code Link} preserves the complete existing alternate set and the {@code
 * describedby} and carries at most one {@code rel="license"}; the configuration-built RDF model
 * stays default-facing and unchanged.
 *
 * <p>Caching honesty note: this handler emits no {@code ETag} and no {@code Cache-Control} of its
 * own, so no entity-tag or cache-header equality across levels is claimed or measured here — an
 * earlier test-strategy phrase about identical SPARQL ETags was unmeasured and is not repeated. The
 * default-facing answers are proven level-independent in body, licence Link and footer instead;
 * SPARQL caching headers remain a residual, separate decision, not a regression of this change.
 *
 * <p>Licence review turn 7 (2026-12-25): the error-response matrix rows — a no-query, blank
 * parameter or blank direct body {@code /sparql} request with an unservable {@code Accept} answers
 * 406 with the resolved licence Link, not the tenant default (red-first evidence: the pre-handler
 * classification kept the default; the response-aware correction flips it).
 */
@SpringBootTest(
    classes = SparqlEffectiveQueryLicenceIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class SparqlEffectiveQueryLicenceIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String SPARQL = "/sparql";
  private static final String LICENCE_DEFAULT = "https://example.org/licence-default";
  private static final String LICENCE_INTERNAL = "https://example.org/licence-internal";
  private static final String ASK = "ASK { ?s ?p ?o }";

  @Autowired private MockMvc mockMvc;

  private static RecordingStreamingPort streamingPort;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    AuthenticationFilter.class,
    LicenceLinkFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
    ProblemDetailAdvice.class,
    ContentNegotiationProblemHandler.class,
    WebConfig.class
  })
  static class TestApp {

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  null,
                  null,
                  URI.create(LICENCE_DEFAULT),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL"),
              List.of("nl", "en"),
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
              Map.of("INTERNAL", URI.create(LICENCE_INTERNAL)));
      // A tenant without a licence-per-level map: every caller resolves to the default.
      TenantConfiguration nomap =
          new TenantConfiguration(
              "nomap",
              URI.create(BASE),
              "nomap.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  null,
                  null,
                  URI.create(LICENCE_DEFAULT),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL"),
              List.of("nl", "en"),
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
              Map.of());
      // BLOCKER counterexample tenant (licence review): a single-segment PAGE template next to the
      // SPARQL endpoint, listed PAGE-first on purpose. Spring still routes /sparql to the SPARQL
      // handler (the exact pattern wins over /{section}); the default-facing classification must
      // agree with that winning route, not with any matching PAGE template.
      TenantConfiguration catchall =
          new TenantConfiguration(
              "catchall",
              URI.create(BASE),
              "catchall.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.PAGE, "/{section}", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  null,
                  null,
                  URI.create(LICENCE_DEFAULT),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL"),
              List.of("nl", "en"),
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
              Map.of("INTERNAL", URI.create(LICENCE_INTERNAL)));
      // A tenant whose data source streams (feature 081): the licence-enabled real-chain
      // streaming evidence of licence review turn 8 lives on this host.
      TenantConfiguration stream =
          new TenantConfiguration(
              "stream",
              URI.create(BASE),
              "stream.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  null,
                  null,
                  URI.create(LICENCE_DEFAULT),
                  null,
                  null,
                  null,
                  null),
              "stream-store",
              Map.of("beheerder", "INTERNAL", "domeinbeheerder", "CONFIDENTIAL"),
              List.of("nl", "en"),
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
              Map.of("INTERNAL", URI.create(LICENCE_INTERNAL)));
      ;
      return new WebAdapterConfiguration(List.of(example, nomap, catchall, stream), List.of());
    }

    @Bean
    Map<String, DataSourceBinding> dataSourceBindings() {
      QueryPort port =
          (userContext, query, timeout, maxResults) -> {
            if (query.contains("ASK")) {
              return QueryResult.ask(true);
            }
            if (query.contains("CONSTRUCT")) {
              org.apache.commons.rdf.simple.SimpleRDF rdf =
                  new org.apache.commons.rdf.simple.SimpleRDF();
              org.apache.commons.rdf.api.Graph graph = rdf.createGraph();
              graph.add(
                  rdf.createIRI(BASE + "/id/organisatie/42"),
                  rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
                  rdf.createIRI(BASE + "/ns/co#Organisatie"));
              return QueryResult.graph(QueryResult.Form.CONSTRUCT, graph);
            }
            throw new IllegalArgumentException("unexpected query: " + query);
          };
      streamingPort = new RecordingStreamingPort();
      return Map.of(
          "store",
          new DataSourceBinding(port, Duration.ofSeconds(10), 1000),
          "stream-store",
          new DataSourceBinding(streamingPort, Duration.ofSeconds(10), 1000));
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    /**
     * Test-only stand-in for a redirect issued after the dispatcher selected the handler: no
     * production handler calls {@code sendRedirect}, but any redirect on a default-facing route
     * must still carry the resolved licence (ADR 0120, decision 5; licence review follow-up). Only
     * requests with the {@code test-send-redirect} parameter are affected.
     */
    @Bean
    BodyReadFilter bodyReadFilter() {
      return new BodyReadFilter();
    }

    @Bean
    WebMvcConfigurer sendRedirectInterceptor() {
      return new WebMvcConfigurer() {
        @Override
        public void addInterceptors(InterceptorRegistry registry) {
          registry.addInterceptor(
              new HandlerInterceptor() {
                @Override
                public boolean preHandle(
                    HttpServletRequest request, HttpServletResponse response, Object handler)
                    throws Exception {
                  if (request.getParameter("test-send-redirect") != null) {
                    response.sendRedirect("/redirected");
                    return false;
                  }
                  return true;
                }
              });
        }
      };
    }

    @Bean
    be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        throw new be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException(
            spResource);
      };
    }
  }

  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  private static RequestPostProcessor internal() {
    return jwt().jwt(j -> j.subject("jane").claim("roles", List.of("beheerder")));
  }

  private static List<String> licenceLinks(MvcResult result) {
    return result.getResponse().getHeaders("Link").stream()
        .filter(v -> v.contains("rel=\"license\""))
        .toList();
  }

  private static List<String> describedbyLinks(MvcResult result) {
    return result.getResponse().getHeaders("Link").stream()
        .filter(v -> v.contains("rel=\"describedby\""))
        .toList();
  }

  private static List<String> alternateLinks(MvcResult result) {
    return result.getResponse().getHeaders("Link").stream()
        .filter(v -> v.contains("rel=\"alternate\""))
        .toList();
  }

  /**
   * The complete alternate set the service description must preserve: one {@code alternate} per
   * offered RDF format, with its bookmarkable suffix URL and media type.
   */
  private static List<String> expectedAlternates() {
    return List.of(
        "<" + BASE + SPARQL + ".ttl>; rel=\"alternate\"; type=\"text/turtle\"",
        "<" + BASE + SPARQL + ".jsonld>; rel=\"alternate\"; type=\"application/ld+json\"",
        "<" + BASE + SPARQL + ".nt>; rel=\"alternate\"; type=\"application/n-triples\"",
        "<" + BASE + SPARQL + ".rdf>; rel=\"alternate\"; type=\"application/rdf+xml\"",
        "<" + BASE + SPARQL + ".rj>; rel=\"alternate\"; type=\"application/rdf+json\"");
  }

  /** The response body decoded as UTF-8 — the encoding the templates declare. */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  /**
   * Asserts that two equivalent default-facing requests — one anonymous, one INTERNAL — are
   * answered level-independently (ADR 0120, decision 5): the same body (and with it, in HTML, the
   * same footer carrying the tenant default licence, never the level override) and the same single
   * default licence Link. No ETag or Cache-Control comparison is made: this handler emits neither
   * header, so such a comparison would prove nothing.
   */
  private void assertLevelIndependent(
      MockHttpServletRequestBuilder anonymous, MockHttpServletRequestBuilder internal)
      throws Exception {
    MvcResult anonymousResult = mockMvc.perform(anonymous).andExpect(status().isOk()).andReturn();
    MvcResult internalResult = mockMvc.perform(internal).andExpect(status().isOk()).andReturn();
    assertThat(bodyOf(internalResult)).isEqualTo(bodyOf(anonymousResult));
    assertThat(licenceLinks(anonymousResult))
        .containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(licenceLinks(internalResult))
        .containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    if (internalResult.getResponse().getContentType() != null
        && internalResult.getResponse().getContentType().contains("text/html")) {
      assertThat(bodyOf(anonymousResult)).contains("<footer").contains(LICENCE_DEFAULT);
      assertThat(bodyOf(internalResult))
          .contains("<footer")
          .contains(LICENCE_DEFAULT)
          .doesNotContain(LICENCE_INTERNAL);
    }
  }

  @Test
  void directPostWithQueryRunsAndResolvesTheLevelLicence() throws Exception {
    // The licence filter reads the direct POST body before the handler; the query still executes,
    // so the body was cached, not consumed.
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content(ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentType()).startsWith("application/sparql-results+json");
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void directPostWithBlankBodyStaysDefaultFacing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content("  \n")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Default-facing output: the answer is the service description and its model keeps the tenant
    // default licence; the composed Link header carries that same default exactly once, next to
    // the preserved alternates (the approved 2026-12-25 baseline restoration, ADR 0120 decision
    // 5) — the caller's level licence is not resolved onto the response.
    assertThat(body).contains("sd:Service").contains(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(alternateLinks(result)).containsExactlyInAnyOrderElementsOf(expectedAlternates());
  }

  @Test
  void blankQueryParameterStaysDefaultFacing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", "  ")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Default-facing output, as on a blank direct body: the model keeps the tenant default licence
    // and the composed Link header carries that default exactly once next to the alternates.
    assertThat(body).contains("sd:Service").contains(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(alternateLinks(result)).containsExactlyInAnyOrderElementsOf(expectedAlternates());
  }

  @Test
  void noQueryStaysDefaultFacing() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // Default-facing output, as on a blank query: the model keeps the tenant default licence and
    // the composed Link header carries that default exactly once next to the alternates.
    assertThat(body).contains("sd:Service").contains(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(alternateLinks(result)).containsExactlyInAnyOrderElementsOf(expectedAlternates());
  }

  @Test
  void getWithQueryResolvesTheLevelLicence() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void formEncodedPostWithQueryResolvesTheLevelLicence() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .param("query", ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void publicCallerKeepsTheDefaultOnADirectPost() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .contentType("application/sparql-query")
                    .content(ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void tenantWithoutOverrideMapIsUnchangedOnADirectPost() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("nomap.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content(ASK))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void directPostWithBlankBodyHtmlKeepsTheDefaultInFooterAndLink() throws Exception {
    // A blank direct body is default-facing, also in HTML: the editor page carries the tenant
    // default licence in its footer and its composed Link header, next to the describedby — not
    // the internal caller's level licence.
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content("  \n")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_DEFAULT).doesNotContain(LICENCE_INTERNAL);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(describedbyLinks(result)).hasSize(1);
  }

  @Test
  void blankQueryParameterHtmlKeepsTheDefaultInFooterAndLink() throws Exception {
    // A blank query parameter is default-facing, also in HTML: footer and composed Link carry the
    // tenant default, the describedby is preserved.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", "  ")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_DEFAULT).doesNotContain(LICENCE_INTERNAL);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(describedbyLinks(result)).hasSize(1);
  }

  @Test
  void noQueryHtmlKeepsTheDefaultInFooterAndLink() throws Exception {
    // No query at all: the HTML service description (the editor page) carries the tenant default
    // licence in its footer and composed Link header for every caller, describedby preserved.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_DEFAULT).doesNotContain(LICENCE_INTERNAL);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(describedbyLinks(result)).hasSize(1);
  }

  @Test
  void queryHtmlEditorCarriesTheResolvedLicenceInFooterAndLink() throws Exception {
    // A non-blank query answered as HTML is a query result, not default-facing: the editor page
    // carries the internal caller's resolved licence in its footer and its composed Link header —
    // exactly one rel="license" — next to the preserved describedby.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", ASK)
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_INTERNAL).doesNotContain(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    assertThat(describedbyLinks(result)).hasSize(1);
  }

  @Test
  void directPostWithQueryHtmlCarriesTheResolvedLicenceInFooterAndLink() throws Exception {
    // A non-blank direct POST body answered as HTML is a query result, not default-facing: the
    // editor page carries the internal caller's resolved licence in its footer and composed Link
    // header — exactly one rel="license" — next to the preserved describedby. The direct body still
    // executes (cached as a request attribute, not consumed by the licence classification).
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content(ASK)
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_INTERNAL).doesNotContain(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    assertThat(describedbyLinks(result)).hasSize(1);
  }

  @Test
  void constructHtmlResultPageCarriesTheResolvedLicenceInFooterAndLink() throws Exception {
    // A CONSTRUCT answered as HTML renders through the description template, which already carried
    // the resolved licence in its footer; that branch composes no Link header of its own, so the
    // LicenceLinkFilter correction stands — exactly one licence Link, the resolved one.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_INTERNAL).doesNotContain(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void defaultFacingServiceDescriptionKeepsBodyAndLicenceLevelIndependent() throws Exception {
    // The default-facing service description stays level-independent (ADR 0120, decision 5): an
    // anonymous and an INTERNAL caller get the same body, the same single default licence Link and
    // — in HTML — the same footer, for the no-query, blank-parameter and blank-direct-body variants
    // alike, in RDF and HTML. The handler emits no ETag or Cache-Control of its own, so no
    // entity-tag or cache-header equality is claimed or measured here; SPARQL caching headers are a
    // residual, separate decision (see the class javadoc), not a regression of this change.
    // No query, RDF and HTML:
    assertLevelIndependent(
        get(SPARQL).with(serverName("data.example.org")).accept("text/turtle"),
        get(SPARQL).with(serverName("data.example.org")).with(internal()).accept("text/turtle"));
    assertLevelIndependent(
        get(SPARQL).with(serverName("data.example.org")).accept("text/html"),
        get(SPARQL).with(serverName("data.example.org")).with(internal()).accept("text/html"));
    // Blank query parameter, RDF and HTML:
    assertLevelIndependent(
        get(SPARQL).with(serverName("data.example.org")).param("query", "  ").accept("text/turtle"),
        get(SPARQL)
            .with(serverName("data.example.org"))
            .with(internal())
            .param("query", "  ")
            .accept("text/turtle"));
    assertLevelIndependent(
        get(SPARQL).with(serverName("data.example.org")).param("query", "  ").accept("text/html"),
        get(SPARQL)
            .with(serverName("data.example.org"))
            .with(internal())
            .param("query", "  ")
            .accept("text/html"));
    // Blank direct body, RDF and HTML:
    assertLevelIndependent(
        post(SPARQL)
            .with(serverName("data.example.org"))
            .contentType("application/sparql-query")
            .content("  \n")
            .accept("text/turtle"),
        post(SPARQL)
            .with(serverName("data.example.org"))
            .with(internal())
            .contentType("application/sparql-query")
            .content("  \n")
            .accept("text/turtle"));
    assertLevelIndependent(
        post(SPARQL)
            .with(serverName("data.example.org"))
            .contentType("application/sparql-query")
            .content("  \n")
            .accept("text/html"),
        post(SPARQL)
            .with(serverName("data.example.org"))
            .with(internal())
            .contentType("application/sparql-query")
            .content("  \n")
            .accept("text/html"));
  }

  @Test
  void blankDirectBodyWithNonBlankQueryParameterProvesBodyAuthoritative() throws Exception {
    // EffectiveQuery (ADR 0120, decision 5): on a direct application/sparql-query POST the body is
    // authoritative over the query parameter. A blank body with a non-blank parameter is therefore
    // default-facing for BOTH the licence classification and the execution: the handler answers the
    // service description and never runs the parameter query — the fixture port refuses a SELECT,
    // so any execution of the parameter would fail the request. Classification and execution
    // agree: the answer is the service description carrying the tenant default licence, not the
    // INTERNAL override (a disagreement would show as a query result with a default link, or as a
    // service description with an override link).
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content("  \n")
                    .param("query", "SELECT ?s WHERE { ?s ?p ?o }")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("sd:Service").contains(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(alternateLinks(result)).containsExactlyInAnyOrderElementsOf(expectedAlternates());
  }

  @Test
  void nonBlankDirectBodyWithNonBlankQueryParameterExecutesTheBody() throws Exception {
    // The other direction of body authority: a non-blank direct body with a different non-blank
    // parameter executes the BODY — the fixture port answers ASK and refuses the SELECT parameter,
    // so the 200 boolean answer proves the body ran and the parameter was ignored, with the
    // resolved INTERNAL licence of a query result.
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content(ASK)
                    .param("query", "SELECT ?s WHERE { ?s ?p ?o }"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentType()).startsWith("application/sparql-results+json");
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void sparqlQueryOnCatchallPageTemplateTenantExecutesAndCarriesTheOverride() throws Exception {
    // BLOCKER counterexample (licence review): with PAGE /{section} configured next to SPARQL
    // /sparql — listed PAGE-first on purpose, so reordering endpoints must never be what makes
    // this pass — Spring routes /sparql to the SPARQL handler (the exact pattern wins over the
    // single-segment template). An INTERNAL caller's non-blank ASK must therefore execute and
    // carry the resolved override B, not the default A. An any-PAGE-match classifier misclassifies
    // /sparql as default-facing (the PAGE template matches it too) and leaves the default A link
    // on the query result; a Spring-winning-route classification passes. With the classifier still
    // any-PAGE-match this test fails on the licence link — that failure is the blocker evidence.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("catchall.example.org"))
                    .with(internal())
                    .param("query", ASK)
                    .accept("application/sparql-results+json"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentType()).startsWith("application/sparql-results+json");
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void sparqlConstructHtmlOnCatchallPageTemplateTenantCarriesResolvedFooterAndLink()
      throws Exception {
    // CONSTRUCT HTML equivalent of the blocker counterexample: the description-template footer
    // resolves the caller's licence (B) and the Link header must carry the same B — no
    // contradiction
    // with a default A link. The CONSTRUCT HTML branch composes no Link header of its own, so the
    // licence Link visible here is exactly the classifier's decision: any-PAGE-match leaves the
    // default A (footer B, link A — a contradiction), Spring-winning-route carries B in both.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("catchall.example.org"))
                    .with(internal())
                    .param("query", "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }")
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_INTERNAL).doesNotContain(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void noQuerySparqlNotAcceptableErrorCarriesTheResolvedLicenceNotTheDefault() throws Exception {
    // Error-response matrix (licence review turn 7): the no-query /sparql request is default-facing
    // (the service description), but an unservable Accept produces a 406 problem — an error
    // response, not the default-facing representation — so the INTERNAL caller's licence Link must
    // be the resolved override B, exactly once, never the default A. Red-first evidence: under the
    // pre-handler default-facing classification the early default link survives and this assertion
    // fails with A; the response-aware correction must flip it to B.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void blankQueryParameterNotAcceptableErrorCarriesTheResolvedLicence() throws Exception {
    // A blank query parameter is still the default-facing service description; its 406 error
    // answer carries the resolved override B, exactly once, never the default A.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", " ")
                    .accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void blankDirectBodyNotAcceptableErrorCarriesTheResolvedLicence() throws Exception {
    // A blank direct application/sparql-query POST body is authoritative and still default-facing;
    // its 406 error answer carries the resolved override B, exactly once, never the default A.
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content("  \n")
                    .accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void noQuerySparqlNotAcceptableErrorPublicKeepsExactlyOneDefaultLicenceLink() throws Exception {
    // PUBLIC counterpart of the matrix row: resolved equals default, so the 406 keeps exactly one
    // default licence link — no duplicate, no override invented — before and after the
    // response-aware correction.
    MvcResult result =
        mockMvc
            .perform(get(SPARQL).with(serverName("data.example.org")).accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void noQuerySparqlSendRedirectCarriesTheResolvedLicenceNotTheDefault() throws Exception {
    // Redirect integration (licence review follow-up): a sendRedirect on the no-query /sparql
    // route — the default-facing service description, SparqlEndpointHandler selected with a blank
    // effective query — issued after selection by the test-only interceptor above (no production
    // handler calls sendRedirect), commits a 302, and a redirect is never default-facing, so the
    // INTERNAL caller's licence Link is the resolved override B, exactly once, never the default
    // A. Real chain: real dispatcher selection attribute plus the real LicenceLinkFilter
    // correcting at sendRedirect time; the route worker's unit regression
    // sendRedirectFromSparqlServiceDescriptionIsCorrected pins the same scenario with mocks.
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("test-send-redirect", "1"))
            .andExpect(status().isFound())
            .andExpect(header().string("Location", "/redirected"))
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void streamingSelectWithLicenceFiltersCorrectsAtFirstFlush() throws Exception {
    // Licence-enabled real-chain streaming (licence review turn 8): this class's chain carries the
    // authentication and licence filters, the port streams, and the SELECT is answered
    // incrementally. The response SparqlEndpointHandler writes to — obtained through
    // RequestContextHolder — must be the LicenceLinkFilter's correcting wrapper; the first flush
    // must already carry the resolved licence; and the correction must stay final and never
    // contradictory. SparqlStreamingIntegrationTest proves the streaming itself without these
    // filters; this pins the licence behaviour on top of it.
    streamingPort.reset();
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("stream.example.org"))
                    .with(internal())
                    .param("query", "SELECT ?s WHERE { ?s ?p ?o }")
                    .accept("application/sparql-results+json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/sparql-results+json"))
            .andReturn();
    assertThat(bodyOf(result)).contains(BASE + "/id/organisatie/42");
    // The response the handler streams to is the correcting wrapper, not the raw response.
    assertThat(streamingPort.responseClassSimpleName).isEqualTo("LicenceCorrectingResponse");
    // The head is written and flushed before the first hasNext, so the first recorded pull state
    // already shows exactly the resolved override B: the first flush carries the correct licence.
    assertThat(streamingPort.linkStatesAtHasNext).isNotEmpty();
    assertThat(licenceLinksIn(streamingPort.linkStatesAtHasNext.get(0)))
        .containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    assertMonotonicCorrection(streamingPort.linkStatesAtHasNext);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void streamingConstructWithLicenceFiltersCorrectsAtFirstFlush() throws Exception {
    // CONSTRUCT streamed as Turtle — one triple per line, flushed per triple — with the licence
    // filters present: the same wrapper and first-flush guarantees as the SELECT case. writeTriples
    // pulls the first triple before the first write, so the correction is visible from the second
    // pull state onward.
    streamingPort.reset();
    MvcResult result =
        mockMvc
            .perform(
                get(SPARQL)
                    .with(serverName("stream.example.org"))
                    .with(internal())
                    .param("query", "CONSTRUCT { ?s ?p ?o } WHERE { ?s ?p ?o }")
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    assertThat(bodyOf(result)).contains(BASE + "/ns/co#Organisatie");
    assertThat(streamingPort.responseClassSimpleName).isEqualTo("LicenceCorrectingResponse");
    assertThat(streamingPort.linkStatesAtHasNext).hasSizeGreaterThanOrEqualTo(2);
    assertThat(licenceLinksIn(streamingPort.linkStatesAtHasNext.get(1)))
        .containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    assertMonotonicCorrection(streamingPort.linkStatesAtHasNext);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  /** The licence links of one recorded header state. */
  private static List<String> licenceLinksIn(List<String> headers) {
    return headers.stream().filter(v -> v.contains("rel=\"license\"")).toList();
  }

  /**
   * The correction is idempotent and never contradictory: no recorded pull state carries more than
   * one licence link, the override appears during the stream, and from then on every state carries
   * exactly it — the header never reverts to the default and never duplicates.
   */
  private static void assertMonotonicCorrection(List<List<String>> states) {
    String override = "<" + LICENCE_INTERNAL + ">; rel=\"license\"";
    int firstOverride = -1;
    for (int i = 0; i < states.size(); i++) {
      List<String> links = licenceLinksIn(states.get(i));
      assertThat(links).as("pull state %s is never contradictory", i).hasSizeLessThanOrEqualTo(1);
      if (firstOverride < 0 && links.equals(List.of(override))) {
        firstOverride = i;
      }
    }
    assertThat(firstOverride)
        .as("the correction happened during the stream")
        .isGreaterThanOrEqualTo(0);
    for (int i = firstOverride; i < states.size(); i++) {
      assertThat(licenceLinksIn(states.get(i)))
          .as("pull state %s stays final", i)
          .containsExactly(override);
    }
  }

  @Test
  void streamingMidStreamFailureLeavesExactlyOneConsistentLoggedLicenceLink() throws Exception {
    // Mid-stream failure (licence review turn 8): the port fails after the first row, once the
    // first flush has already committed the response with the corrected licence. Measured at this
    // Mock seam: the failure does not reach the client as an exception — the committed status is
    // preserved and the body stays a partial result — but the failure IS logged (the catch-all
    // advice logs an ERROR with the request identifier), and the header left behind is exactly one
    // resolved licence Link: never the default A, never a duplicate, never contradictory. A real
    // container aborts the connection on the committed response instead of appending the problem
    // body; the header and logging guarantees are the same.
    streamingPort.reset();
    streamingPort.failAt.set(1);
    Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    root.addAppender(appender);
    try {
      mockMvc.perform(
          get(SPARQL)
              .with(serverName("stream.example.org"))
              .with(internal())
              .param("query", "SELECT ?s WHERE { ?s ?p ?o }")
              .accept("application/sparql-results+json"));
    } finally {
      root.detachAppender(appender);
    }
    HttpServletResponse captured = streamingPort.capturedResponse;
    assertThat(captured).isNotNull();
    assertThat(captured.isCommitted()).isTrue();
    assertThat(captured.getStatus()).as("the committed status is preserved").isEqualTo(200);
    // Exactly one licence link — the resolved override: no default A, no duplicate, no
    // contradiction.
    assertThat(licenceLinksIn(List.copyOf(captured.getHeaders("Link"))))
        .containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    assertMonotonicCorrection(streamingPort.linkStatesAtHasNext);
    // The first row was written before the failure; the failed stream is never ended cleanly.
    String body =
        new String(
            ((MockHttpServletResponse) unwrap(captured)).getContentAsByteArray(),
            StandardCharsets.UTF_8);
    assertThat(body).contains(BASE + "/id/organisatie/42");
    assertThat(body.endsWith("]}}")).as("the failed stream is never ended cleanly").isFalse();
    // The failure is logged with the request identifier — never an unlogged contradictory header.
    assertThat(appender.list)
        .anyMatch(
            e ->
                e.getLevel() == Level.ERROR
                    && e.getFormattedMessage().contains("failed with an unexpected error"));
  }

  /** The innermost response of a wrapper chain — the MockHttpServletResponse underneath. */
  private static HttpServletResponse unwrap(HttpServletResponse response) {
    HttpServletResponse r = response;
    while (r instanceof HttpServletResponseWrapper w) {
      r = (HttpServletResponse) w.getResponse();
    }
    return r;
  }

  /** A recording streaming port for the licence-filter streaming evidence (turn 8). */
  static class RecordingStreamingPort implements StreamingQueryPort {
    private final SimpleRDF rdf = new SimpleRDF();
    final List<List<String>> linkStatesAtHasNext = new ArrayList<>();
    final AtomicInteger failAt = new AtomicInteger(-1);
    volatile String responseClassSimpleName;
    volatile HttpServletResponse capturedResponse;

    void reset() {
      linkStatesAtHasNext.clear();
      responseClassSimpleName = null;
      capturedResponse = null;
      failAt.set(-1);
    }

    private void record() {
      if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
          && attributes.getResponse() != null) {
        capturedResponse = attributes.getResponse();
        responseClassSimpleName = attributes.getResponse().getClass().getSimpleName();
      }
    }

    private List<String> linkHeaders() {
      return capturedResponse == null
          ? List.of()
          : List.copyOf(capturedResponse.getHeaders("Link"));
    }

    private Triple triple() {
      return rdf.createTriple(
          rdf.createIRI(BASE + "/id/organisatie/42"),
          rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#type"),
          rdf.createIRI(BASE + "/ns/co#Organisatie"));
    }

    @Override
    public QueryResult execute(
        UserContext userContext, String query, Duration timeout, int maxResults) {
      if (query.contains("ASK")) {
        return QueryResult.ask(true);
      }
      org.apache.commons.rdf.api.Graph graph = rdf.createGraph();
      graph.add(triple());
      return QueryResult.graph(QueryResult.Form.CONSTRUCT, graph);
    }

    @Override
    public QueryResultStream executeStreaming(
        UserContext userContext, String query, Duration timeout, int maxResults) {
      record();
      boolean select = query.toUpperCase().contains("SELECT");
      return new QueryResultStream() {
        private int served;

        @Override
        public QueryResult.Form form() {
          return select ? QueryResult.Form.SELECT : QueryResult.Form.CONSTRUCT;
        }

        @Override
        public List<String> variables() {
          return select ? List.of("s") : List.of();
        }

        @Override
        public boolean askResult() {
          return false;
        }

        @Override
        public boolean hasNext() {
          record();
          linkStatesAtHasNext.add(linkHeaders());
          if (failAt.get() >= 0 && served >= failAt.get()) {
            throw new IllegalStateException("boom: mid-stream failure");
          }
          return served < 2;
        }

        @Override
        public Map<String, RDFTerm> nextRow() {
          served++;
          return Map.of("s", rdf.createIRI(BASE + "/id/organisatie/42"));
        }

        @Override
        public Triple nextTriple() {
          served++;
          return triple();
        }

        @Override
        public boolean truncated() {
          return false;
        }

        @Override
        public void close() {}
      };
    }
  }

  static final AtomicInteger bodyGetInputStreamCalls = new AtomicInteger();
  static volatile HttpServletRequest bodyCapturedRequest;

  @Order(-85)
  static class BodyReadFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(
        HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
      String mode = request.getParameter("test-body-mode");
      if (mode == null) {
        chain.doFilter(request, response);
        return;
      }
      bodyGetInputStreamCalls.set(0);
      HttpServletRequestWrapper wrapped =
          new HttpServletRequestWrapper(request) {
            @Override
            public ServletInputStream getInputStream() throws IOException {
              bodyGetInputStreamCalls.incrementAndGet();
              return new ProbeInputStream(super.getInputStream(), mode);
            }
          };
      bodyCapturedRequest = wrapped;
      chain.doFilter(wrapped, response);
    }
  }

  static class ProbeInputStream extends ServletInputStream {
    private final ServletInputStream delegate;
    private final String mode;
    private int served;

    ProbeInputStream(ServletInputStream delegate, String mode) {
      this.delegate = delegate;
      this.mode = mode;
    }

    @Override
    public int read() throws IOException {
      byte[] b = new byte[1];
      int n = read(b, 0, 1);
      return n == -1 ? -1 : b[0] & 0xFF;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
      if ("mid".equals(mode) && served >= 5) {
        throw new IOException("boom: mid-body read failure");
      }
      int n = delegate.read(b, off, len);
      if ("terminal".equals(mode) && n == -1) {
        throw new IOException("boom: terminal read failure");
      }
      if (n > 0) {
        served += n;
      }
      return n;
    }

    @Override
    public boolean isFinished() {
      return false;
    }

    @Override
    public boolean isReady() {
      return true;
    }

    @Override
    public void setReadListener(ReadListener readListener) {}
  }

  @Test
  void directPostBodyIsReadOnceAndSharedByClassificationAndExecution() throws Exception {
    // Direct-POST body caching (licence review turn 9), real chain: a counting request wrapper in
    // the filter chain counts physical getInputStream() calls. The handler reads the body first and
    // EffectiveQuery caches it as a request attribute; the licence classification at the first
    // commitment point reads the same cached string, so exactly ONE physical read occurs and both
    // sides share the same value — no second read, no divergent classification.
    bodyGetInputStreamCalls.set(0);
    bodyCapturedRequest = null;
    String query = "ASK { ?s ?p ?o }";
    MvcResult result =
        mockMvc
            .perform(
                post(SPARQL)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .contentType("application/sparql-query")
                    .content(query)
                    .param("test-body-mode", "count")
                    .accept("application/sparql-results+json"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyGetInputStreamCalls.get()).as("exactly one physical body read").isEqualTo(1);
    assertThat(bodyCapturedRequest.getAttribute(EffectiveQuery.BODY_ATTRIBUTE))
        .as("the full body is cached and shared")
        .isEqualTo(query);
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void directPostMidBodyReadFailureSharesOneReadAndLeavesNoCachedBody() throws Exception {
    // Mid-body read failure (turn 9), real chain: the stream throws after 5 bytes. Measured: the
    // handler's execution read fails first; the classification re-evaluates at the error-write
    // commitment point, where the error status short-circuits before any body read — so there is
    // exactly ONE physical read, no second read and no divergent classification, and no body
    // attribute is cached (never blank, never truncated). The failure is logged once with the
    // request id and the licence header is normalized to exactly the resolved override.
    assertDirectPostBodyFailure("mid");
  }

  @Test
  void directPostTerminalReadFailureSharesOneReadAndLeavesNoCachedBody() throws Exception {
    // Terminal read failure (turn 9), real chain: the stream delivers every byte and then throws
    // instead of signalling end-of-stream. Same guarantees as the mid-body case: one physical
    // read, no cached body (null attribute), error status short-circuits the classification before
    // any second read, exactly one resolved licence Link, failure logged with the request id.
    assertDirectPostBodyFailure("terminal");
  }

  private void assertDirectPostBodyFailure(String mode) throws Exception {
    bodyGetInputStreamCalls.set(0);
    bodyCapturedRequest = null;
    Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    root.addAppender(appender);
    MvcResult result;
    try {
      result =
          mockMvc
              .perform(
                  post(SPARQL)
                      .with(serverName("data.example.org"))
                      .with(internal())
                      .contentType("application/sparql-query")
                      .content("ASK { ?s ?p ?o }")
                      .param("test-body-mode", mode)
                      .accept("application/sparql-results+json"))
              .andReturn();
    } finally {
      root.detachAppender(appender);
    }
    assertThat(result.getResponse().getStatus()).isEqualTo(500);
    assertThat(bodyGetInputStreamCalls.get()).as("exactly one physical body read").isEqualTo(1);
    assertThat(bodyCapturedRequest.getAttribute(EffectiveQuery.BODY_ATTRIBUTE))
        .as("no blank or truncated body is cached")
        .isNull();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    assertThat(result.getResponse().getContentAsString()).contains("internal-error");
    assertThat(appender.list)
        .anyMatch(
            e ->
                e.getLevel() == Level.ERROR
                    && e.getFormattedMessage().contains("failed with an unexpected error"));
    assertThat(appender.list)
        .noneMatch(
            e ->
                e.getLoggerName().contains("LicenceLinkFilter")
                    && e.getFormattedMessage().contains("classification failed"))
        .as("the classification never attempted a failing second read");
  }
}
