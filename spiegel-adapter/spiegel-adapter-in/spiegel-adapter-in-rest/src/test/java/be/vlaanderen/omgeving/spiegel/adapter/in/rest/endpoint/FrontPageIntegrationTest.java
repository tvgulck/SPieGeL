package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceLinkFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Feature 013 (FR-HTML-02, ADR 0031 decision 13): the {@code page} endpoint serves the domain's
 * front page — HTML by default with the dataset facts, the licence and links to the dataset
 * description, the SPARQL endpoint and the document scheme; in an RDF format the dataset
 * description itself. The page language is negotiated like any page (feature 012).
 *
 * <p>Feature 092 (FR-META-02, ADR 0120 decision 5; product-owner approval of 2026-12-25): the front
 * page is default-facing, so HTML and RDF answers carry exactly one tenant-default licence Link —
 * never the caller's per-level override — next to the preserved describedby (HTML) and with the
 * default licence in model and footer, for PUBLIC and INTERNAL callers alike, also on a templated
 * page route.
 *
 * <p>Licence review turn 7 (2026-12-25): the error-response matrix — an unservable {@code Accept}
 * on the default-facing front page or templated page answers 406 with the caller's resolved licence
 * Link, not the tenant default (red-first evidence: the pre-handler classification left the default
 * in place; the response-aware correction flips it) — and the HTML error variant (405 on POST /)
 * pins footer-Link agreement. The no-default fixture is proven structurally: parsed RDF models and
 * embedded JSON-LD carry no licence predicate in any namespace, and the schema.org block no licence
 * key.
 */
@SpringBootTest(
    classes = FrontPageIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class FrontPageIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String LICENCE = "https://example.org/licence";
  // Deliberately not a superstring of LICENCE, so contains/doesNotContain stay unambiguous.
  private static final String LICENCE_INTERNAL = "https://example.org/terms/internal";
  private static final String TEMPLATED_PAGE = "/info/foo";

  @Autowired private MockMvc mockMvc;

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
                  new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null),
                  // A templated page route: the router matches /info/foo through the URI template,
                  // and the default-facing classification must classify it the same way.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.PAGE, "/info/{section}", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain",
                  "An example dataset",
                  null,
                  URI.create(LICENCE),
                  null,
                  null,
                  null,
                  null),
              "store",
              Map.of("beheerder", "INTERNAL"),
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
      // No-default-licence fixture: dataset metadata without a licence, but an INTERNAL override
      // map — the default-facing front page must invent no licence Link and no override.
      TenantConfiguration nodefault =
          new TenantConfiguration(
              "nodefault",
              URI.create(BASE),
              "nodefault.example.org",
              null,
              List.of(
                  new EndpointConfiguration(EndpointConfiguration.Kind.PAGE, "/", null, 0, null)),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of(),
              new TenantConfiguration.DatasetMetadata(
                  "Example domain", "An example dataset", null, null, null, null, null, null),
              "store",
              Map.of("beheerder", "INTERNAL"),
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
      return new WebAdapterConfiguration(List.of(example, nodefault), List.of());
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
    Map<String, be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding>
        dataSourceBindings() {
      return Map.of(
          "store",
          new be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding(
              (userContext, query, timeout, maxResults) ->
                  be.vlaanderen.omgeving.spiegel.application.port.out.QueryResult.ask(true),
              java.time.Duration.ofSeconds(10),
              1000));
    }

    @Bean
    be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        throw new ResourceNotFoundException(spResource);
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

  /** The response body decoded as UTF-8 — the encoding the templates declare. */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  /**
   * The contents of every {@code <script type="application/ld+json">} element without an id — the
   * domain JSON-LD embeds (the schema.org block carries an id and is read via {@link #scriptById}).
   */
  private static List<String> jsonLdScripts(String html) {
    List<String> scripts = new ArrayList<>();
    String marker = "<script type=\"application/ld+json\">";
    for (int i = html.indexOf(marker); i >= 0; i = html.indexOf(marker, i + marker.length())) {
      int open = html.indexOf('>', i);
      int end = html.indexOf("</script>", open);
      scripts.add(html.substring(open + 1, end));
    }
    return scripts;
  }

  /** The content of the {@code <script>} element with the given id, or {@code null} when absent. */
  private static String scriptById(String html, String id) {
    int start = html.indexOf("<script id=\"" + id + "\"");
    if (start < 0) {
      return null;
    }
    int open = html.indexOf('>', start);
    int end = html.indexOf("</script>", open);
    return html.substring(open + 1, end);
  }

  @Test
  void frontPageIsHtmlByDefaultWithDatasetFactsAndLinks() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(header().string("Content-Language", "nl"))
            .andReturn();
    // FR-META-02 (feature 092, product-owner approval of 2026-12-25): the composed Link carries
    // the describedby plus exactly one tenant-default licence Link — the describedby-only
    // expectation predates that approved baseline correction.
    assertThat(describedbyLinks(result))
        .containsExactly(
            "<" + BASE + "/.well-known/void>; rel=\"describedby\"; type=\"text/turtle\"");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
    String body = result.getResponse().getContentAsString();
    assertThat(body).contains("Example domain").contains("An example dataset");
    assertThat(body)
        .contains(BASE + "/.well-known/void")
        .contains(BASE + "/sparql")
        .contains(BASE + "/doc/{concept}/{id}");
    assertThat(body).contains(LICENCE);
  }

  @Test
  void frontPageLanguageIsNegotiated() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/?lang=en").with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andExpect(header().string("Content-Language", "en"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains("lang=\"en\"");
  }

  @Test
  void frontPageServesTheDatasetDescriptionAsRdf() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    assertThat(result.getResponse().getContentAsString())
        .contains("void:Dataset")
        .contains("Example domain");
  }

  @Test
  void frontPageHtmlCarriesExactlyOneDefaultLicenceLinkForPublicAndInternal() throws Exception {
    // FR-META-02 (feature 092, ADR 0120 decision 5; product-owner approval of 2026-12-25): the
    // default-facing front page carries the tenant default licence — never the INTERNAL caller's
    // override — as exactly one licence Link next to the preserved describedby, with the same
    // default in the embedded model and the footer, for PUBLIC and INTERNAL alike.
    MvcResult publicResult =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get("/").with(serverName("data.example.org")).with(internal()).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    for (MvcResult result : List.of(publicResult, internalResult)) {
      assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
      assertThat(describedbyLinks(result)).hasSize(1);
      String body = bodyOf(result);
      assertThat(body).contains("<footer").contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
    }
    // Level-independent: both callers get the same default-facing page.
    assertThat(bodyOf(internalResult)).isEqualTo(bodyOf(publicResult));
  }

  @Test
  void frontPageRdfCarriesExactlyOneDefaultLicenceLinkForPublicAndInternal() throws Exception {
    // In an RDF format the front page serves the dataset description: the default dct:license in
    // the model and exactly one default licence Link, for PUBLIC and INTERNAL alike — never the
    // override.
    MvcResult publicResult =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get("/")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    for (MvcResult result : List.of(publicResult, internalResult)) {
      assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
      String body = bodyOf(result);
      assertThat(body).contains("void:Dataset").contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
    }
  }

  @Test
  void templatedPageRdfKeepsDefaultModelAndDefaultLicenceLinkTogether() throws Exception {
    // Route-template classification (ADR 0120, decision 5): the router matches /info/foo through
    // the /info/{section} URI template, and the default-facing classification matches it with the
    // same PathPattern semantics — so the RDF answer keeps the default model and exactly one
    // default licence Link together, for PUBLIC and INTERNAL alike, never the override.
    MvcResult publicResult =
        mockMvc
            .perform(get(TEMPLATED_PAGE).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get(TEMPLATED_PAGE)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    for (MvcResult result : List.of(publicResult, internalResult)) {
      assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
      String body = bodyOf(result);
      assertThat(body).contains("void:Dataset").contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
    }
    // Level-independent on the templated route too, not only on exact /: PUBLIC and INTERNAL get
    // the same default-facing RDF body — default model and default licence Link together.
    assertThat(bodyOf(internalResult)).isEqualTo(bodyOf(publicResult));
  }

  @Test
  void templatedPageHtmlKeepsDefaultFooterAndExactlyOneDefaultLicenceLink() throws Exception {
    // The HTML answer on the templated route composes the describedby plus exactly one default
    // licence Link, with the default in model and footer — never the INTERNAL override.
    MvcResult result =
        mockMvc
            .perform(
                get(TEMPLATED_PAGE)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
    assertThat(describedbyLinks(result)).hasSize(1);
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
  }

  @Test
  void templatedPageHtmlPublicKeepsDefaultFooterAndExactlyOneDefaultLicenceLink() throws Exception {
    // PUBLIC counterpart of the INTERNAL templated-HTML case: the same default-facing output —
    // exactly one default licence Link next to the describedby, default model and footer.
    MvcResult result =
        mockMvc
            .perform(get(TEMPLATED_PAGE).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
    assertThat(describedbyLinks(result)).hasSize(1);
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
  }

  @Test
  void frontPageEmbeddedModelsCarryTheDefaultLicenceForPublicAndInternal() throws Exception {
    // Explicit embedded-model evidence: the domain JSON-LD embed and the schema.org block of the
    // HTML front page carry the tenant default licence — never the override — for PUBLIC and
    // INTERNAL alike; the HTML body (model included) and the RDF model are identical across
    // levels.
    MvcResult publicResult =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get("/").with(serverName("data.example.org")).with(internal()).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    for (MvcResult result : List.of(publicResult, internalResult)) {
      String body = bodyOf(result);
      boolean embedCarriesDefault = false;
      for (String script : jsonLdScripts(body)) {
        assertThat(script).doesNotContain(LICENCE_INTERNAL);
        if (script.contains(LICENCE)) {
          embedCarriesDefault = true;
        }
      }
      assertThat(embedCarriesDefault).as("the JSON-LD embed carries the default licence").isTrue();
      String schemaOrg = scriptById(body, "schema-org");
      assertThat(schemaOrg).as("the schema.org block exists").isNotNull();
      assertThat(schemaOrg).contains("license").contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
    }
    assertThat(bodyOf(internalResult)).isEqualTo(bodyOf(publicResult));

    MvcResult publicRdf =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalRdf =
        mockMvc
            .perform(
                get("/")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    // RDF model comparison across levels: byte-identical, default licence included.
    assertThat(bodyOf(internalRdf)).isEqualTo(bodyOf(publicRdf));
    assertThat(bodyOf(publicRdf)).contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
  }

  @Test
  void noDefaultLicenceFrontPageHtmlInventsNoOverride() throws Exception {
    // No-default-licence fixture: the tenant configures no default licence but an INTERNAL
    // override map. The default-facing front page must invent no licence Link — for PUBLIC and
    // INTERNAL alike — and must not show the override in model or footer.
    MvcResult publicResult =
        mockMvc
            .perform(get("/").with(serverName("nodefault.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get("/")
                    .with(serverName("nodefault.example.org"))
                    .with(internal())
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    for (MvcResult result : List.of(publicResult, internalResult)) {
      assertThat(licenceLinks(result)).isEmpty();
      String body = bodyOf(result);
      assertThat(body).doesNotContain(LICENCE_INTERNAL).doesNotContain("<footer");
      // Structural inspection of the embedded models, so no embedded licence can evade the
      // footer and Link checks: every domain JSON-LD embed is parsed and must carry no licence
      // predicate in any namespace (a compacted dct:license key included), and the schema.org
      // block must carry no licence key — its remote @context is deliberately not resolved.
      for (String script : jsonLdScripts(body)) {
        assertNoLicencePredicate(script, Lang.JSONLD);
      }
      String schemaOrg = scriptById(body, "schema-org");
      assertThat(schemaOrg).as("the schema.org block exists").isNotNull();
      assertNoLicenceKey(schemaOrg);
    }
  }

  @Test
  void noDefaultLicenceFrontPageRdfInventsNoOverride() throws Exception {
    // RDF equivalent of the no-default fixture: no licence Link, no dct:license triple in the
    // model, no override invented — for PUBLIC and INTERNAL alike.
    MvcResult publicResult =
        mockMvc
            .perform(get("/").with(serverName("nodefault.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get("/")
                    .with(serverName("nodefault.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    for (MvcResult result : List.of(publicResult, internalResult)) {
      assertThat(licenceLinks(result)).isEmpty();
      String body = bodyOf(result);
      assertThat(body).doesNotContain(LICENCE_INTERNAL).doesNotContain("purl.org/dc/terms/license");
      // Structural proof, not only a full-string check: the parsed model carries no licence
      // predicate in any namespace. A serializer writing the prefixed form dct:license would
      // evade the string check above; the parse cannot.
      assertNoLicencePredicate(body, Lang.TURTLE);
    }
    // The JSON-LD variant structurally as well, for the INTERNAL caller that could invent the
    // override: no licence Link and no licence predicate in the parsed model.
    MvcResult jsonLd =
        mockMvc
            .perform(
                get("/")
                    .with(serverName("nodefault.example.org"))
                    .with(internal())
                    .accept("application/ld+json"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(jsonLd)).isEmpty();
    assertNoLicencePredicate(bodyOf(jsonLd), Lang.JSONLD);
  }

  @Test
  void contextPathTemplatedPageRdfKeepsDefaultModelAndDefaultLicenceLink() throws Exception {
    // Spring path-within-application classification (ADR 0120, decision 5): with the application
    // mounted under /ctx, the router matches /ctx/info/foo through /info/{section} on the path
    // within the application, and the default-facing classification must use that same path — not
    // the raw request URI. The RDF answer keeps the default model and exactly one default licence
    // Link for PUBLIC and INTERNAL alike. With a raw-request-URI classifier the INTERNAL case
    // misclassifies and carries the override — that failure is the counterexample evidence.
    MvcResult publicResult =
        mockMvc
            .perform(
                get("/ctx" + TEMPLATED_PAGE)
                    .contextPath("/ctx")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get("/ctx" + TEMPLATED_PAGE)
                    .contextPath("/ctx")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    for (MvcResult result : List.of(publicResult, internalResult)) {
      assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
      String body = bodyOf(result);
      assertThat(body).contains("void:Dataset").contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
    }
    // Level-independent under the context path as well: PUBLIC and INTERNAL get the same
    // default-facing RDF body on the path within the application.
    assertThat(bodyOf(internalResult)).isEqualTo(bodyOf(publicResult));
  }

  @Test
  void contextPathSparqlNoQueryAnswersServiceDescriptionWithDefaultLicence() throws Exception {
    // No-query SPARQL under the /ctx context path: routing follows the path within the
    // application and the service description carries the tenant default licence — never the
    // INTERNAL override.
    MvcResult result =
        mockMvc
            .perform(
                get("/ctx/sparql")
                    .contextPath("/ctx")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("sd:Service").contains(LICENCE).doesNotContain(LICENCE_INTERNAL);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
  }

  @Test
  void contextPathSparqlQueryExecutesAndCarriesTheResolvedLicence() throws Exception {
    // Query SPARQL under the /ctx context path as INTERNAL: the ASK executes on the path within
    // the application and the query result carries the resolved override B, not the default A.
    MvcResult result =
        mockMvc
            .perform(
                get("/ctx/sparql")
                    .contextPath("/ctx")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("query", "ASK { ?s ?p ?o }")
                    .accept("application/sparql-results+json"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentType()).startsWith("application/sparql-results+json");
    assertThat(result.getResponse().getContentAsString()).contains("\"boolean\":true");
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void frontPageNotAcceptableErrorCarriesTheResolvedLicenceNotTheDefault() throws Exception {
    // Error-response matrix (licence review turn 7): an INTERNAL caller (tenant default A,
    // per-level override B) asks the default-facing front page for an unservable format. The 406
    // problem is an error response, not the default-facing representation, so the licence Link
    // must be the resolved override B — exactly once, never the default A. Red-first evidence:
    // under the pre-handler default-facing classification the filter leaves the early default
    // link untouched and this assertion fails with A; the response-aware correction must flip it.
    MvcResult result =
        mockMvc
            .perform(
                get("/")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void templatedPageNotAcceptableErrorCarriesTheResolvedLicenceNotTheDefault() throws Exception {
    // The same matrix row on the templated page route /info/{section}: the 406 error answer
    // carries the resolved override B, exactly once, never the default A.
    MvcResult result =
        mockMvc
            .perform(
                get(TEMPLATED_PAGE)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void frontPageNotAcceptableErrorPublicKeepsExactlyOneDefaultLicenceLink() throws Exception {
    // PUBLIC counterpart of the matrix row: resolved equals default, so the 406 keeps exactly one
    // default licence link — no duplicate, no override invented — before and after the
    // response-aware correction.
    MvcResult result =
        mockMvc
            .perform(get("/").with(serverName("data.example.org")).accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
  }

  @Test
  void frontPageHtmlErrorPageKeepsFooterAndLinkInAgreement() throws Exception {
    // The HTML error case on the same URI: POST / matches no endpoint method and is answered 405
    // by the no-route fallback, rendered as an HTML error page for an HTML-preferring client. The
    // error page's footer carries the resolved override B (HtmlErrorPages resolves per level), so
    // the Link header must agree — B, exactly once, never A. The 406 rows above are
    // unconditionally application/problem+json (ContentNegotiationProblemHandler has no HTML
    // branch), so this 405 is the HTML error variant on a default-facing URI; it pins footer-Link
    // agreement across the response-aware correction.
    MvcResult result =
        mockMvc
            .perform(
                post("/").with(serverName("data.example.org")).with(internal()).accept("text/html"))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_INTERNAL).doesNotContain(LICENCE);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void templatedPageHtmlBodyIsLevelIndependentAcrossLevels() throws Exception {
    // PUBLIC==INTERNAL comparison on the templated HTML route, not only on exact /: the
    // default-facing templated page answers both levels with the same body, the same single
    // default licence Link next to the describedby, and the same default footer.
    MvcResult publicResult =
        mockMvc
            .perform(get(TEMPLATED_PAGE).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get(TEMPLATED_PAGE)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(bodyOf(internalResult)).isEqualTo(bodyOf(publicResult));
    for (MvcResult result : List.of(publicResult, internalResult)) {
      assertThat(licenceLinks(result)).containsExactly("<" + LICENCE + ">; rel=\"license\"");
      assertThat(describedbyLinks(result)).hasSize(1);
      assertThat(bodyOf(result))
          .contains("<footer")
          .contains(LICENCE)
          .doesNotContain(LICENCE_INTERNAL);
    }
  }

  /**
   * The local name of an IRI or compact key: the part after the last {@code #}, {@code /} or {@code
   * :}.
   */
  private static String localName(String iri) {
    int cut = Math.max(Math.max(iri.lastIndexOf('#'), iri.lastIndexOf('/')), iri.lastIndexOf(':'));
    return iri.substring(cut + 1);
  }

  /**
   * Structural licence-predicate check: parses the RDF and proves no statement carries a licence
   * predicate in any namespace — {@code dct:license}, {@code DCTerms.license}, schema.org {@code
   * license} — which a full-string check misses when the serializer writes the prefixed form. The
   * parsed model must be non-empty, so the check cannot pass vacuously on an unparsed body.
   */
  private static void assertNoLicencePredicate(String rdf, Lang lang) {
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(model, new ByteArrayInputStream(rdf.getBytes(StandardCharsets.UTF_8)), lang);
    assertThat(model.size()).as("the parsed model is non-empty").isPositive();
    List<String> licencePredicates = new ArrayList<>();
    model
        .listStatements()
        .forEachRemaining(
            statement -> {
              String predicate = statement.getPredicate().getURI();
              if (localName(predicate).equalsIgnoreCase("license")) {
                licencePredicates.add(predicate);
              }
            });
    assertThat(licencePredicates)
        .as("no dct:license/DCTerms.license predicate in any namespace")
        .isEmpty();
  }

  /**
   * Structural JSON key check: walks every object key of the parsed JSON and proves none is a
   * licence predicate — {@code license}, {@code dct:license} or the full IRI — so no embedded
   * licence can hide behind a compacted or full-IRI key. Used for the schema.org block, whose
   * remote {@code @context} is deliberately not resolved offline.
   */
  private static void assertNoLicenceKey(String json) {
    List<String> keys = new ArrayList<>();
    try (var reader = Json.createReader(new StringReader(json))) {
      collectKeys(reader.read(), keys);
    }
    List<String> licenceKeys =
        keys.stream().filter(key -> localName(key).equalsIgnoreCase("license")).toList();
    assertThat(licenceKeys).as("no licence key in the embedded JSON").isEmpty();
  }

  private static void collectKeys(JsonValue value, List<String> keys) {
    if (value instanceof JsonObject object) {
      object.forEach(
          (key, child) -> {
            keys.add(key);
            collectKeys(child, keys);
          });
    } else if (value instanceof JsonArray array) {
      array.forEach(child -> collectKeys(child, keys));
    }
  }

  @Test
  void frontPageSendRedirectCarriesTheResolvedLicenceNotTheDefault() throws Exception {
    // Redirect integration (licence review follow-up): a sendRedirect issued after the dispatcher
    // selected the default-facing front-page handler — here by the test-only interceptor above,
    // since no production handler calls sendRedirect — commits a 302, and a redirect is never
    // default-facing, so the INTERNAL caller's licence Link is the resolved override B, exactly
    // once, never the tenant default A. This proves the real handler/filter chain: the real
    // dispatcher sets the selected-handler attribute and the real LicenceLinkFilter corrects at
    // sendRedirect time; the route worker's unit regression
    // sendRedirectFromDefaultFacingPageIsCorrected pins the same scenario with mocks.
    MvcResult result =
        mockMvc
            .perform(
                get("/")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .param("test-send-redirect", "1"))
            .andExpect(status().isFound())
            .andExpect(header().string("Location", "/redirected"))
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }
}
