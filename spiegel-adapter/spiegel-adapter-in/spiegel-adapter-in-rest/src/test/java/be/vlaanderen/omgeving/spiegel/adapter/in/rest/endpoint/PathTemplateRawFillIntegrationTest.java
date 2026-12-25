package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.WebAdapterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.controller.JenaModelHttpMessageConverter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ContentNegotiationProblemHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ProblemDetailAdvice;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import java.net.URI;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Feature 087 security review follow-up (raw fill, narrowed scope), handler-seam tests: a document
 * or subject-bound collection endpoint whose path template is an approved simple shape — clear
 * whole-segment, single-capture placeholders such as {@code {id}} or {@code {id:.{1,10}}} — fills
 * its resource template with the raw request-path pieces aligned against the decoded route match; a
 * complex shape such as {@code {a}-{b}} keeps the legacy decoded fill end to end, dangerous values
 * included, with no new refusal.
 *
 * <p>The use-case stub captures the {@link SpResource} it receives, so each test asserts the exact
 * reconstructed resource URI (namespace + pad + "/" + localid) and that fixed suffixes of the
 * resource template stay in their intended path/query/fragment component. MockMvc's request builder
 * percent-encodes a {@code %} itself, so the raw request target is restored with the {@code rawUri}
 * post-processor. The slice excludes the security auto-configurations and registers the Jena
 * message converter directly, so the requests reach the handler seam under test; it makes no claim
 * about what any shipped filter chain does with percent-encoded request targets. These tests
 * exercise only APIs that exist before the follow-up, so the class also runs against the
 * pre-follow-up production code: the simple-shape raw tests fail there (red-first) and the residual
 * and preservation tests pass there unchanged (byte-identity).
 */
@SpringBootTest(
    classes = PathTemplateRawFillIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true",
      // The security auto-configurations are excluded in this slice so the requests reach the
      // handler seam under test; the Jena converter is registered directly below instead of
      // importing WebConfig (which would import the project's SecurityConfig).
      "spring.autoconfigure.exclude=org.springframework.boot.security.autoconfigure."
          + "SecurityAutoConfiguration,org.springframework.boot.security.autoconfigure.web."
          + "servlet.ServletWebSecurityAutoConfiguration,org.springframework.boot.security."
          + "autoconfigure.web.servlet.SecurityFilterAutoConfiguration,org.springframework."
          + "boot.security.autoconfigure.UserDetailsServiceAutoConfiguration,org.springframework."
          + "boot.security.autoconfigure.actuate.web.servlet."
          + "ManagementWebSecurityAutoConfiguration"
    })
@AutoConfigureMockMvc
class PathTemplateRawFillIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String INVALID_REQUEST_TYPE =
      "https://w3id.org/spiegel/problem/invalid-request";

  @Autowired private MockMvc mockMvc;

  /** The in-memory cache the handlers serve from, reset between tests. */
  private static final StubDescriptionCache cache = new StubDescriptionCache();

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    RequestIdFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
    ProblemDetailAdvice.class,
    ContentNegotiationProblemHandler.class
  })
  static class TestApp {

    static final AtomicReference<SpResource> LAST_RESOURCE = new AtomicReference<>();

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  // A document endpoint whose resource template ends in a fixed fragment, the
                  // shape the describes mode allows (ADR 0089, phase 1).
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}#term"),
                  // A quantified regex with braces — an approved simple shape.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq2/{id:.{1,10}}",
                      null,
                      0,
                      "{base}/id/{id}2F"),
                  // The shipped subject-bound collection shape.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.COLLECTION,
                      "/collection/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  // A mixed multi-capture segment — the approved residual, legacy fill.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docm/{a}-{b}",
                      null,
                      0,
                      "{base}/id/{a}/{b}"),
                  // Review B1: ? in static text is a Spring path wildcard — residual, legacy fill.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docwild/a?/{id}",
                      null,
                      0,
                      "{base}/id/{id}"),
                  // Review H1: the exact required quantified case, resource ending in /tail.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq3/{id:.{1,10}}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  // Review H1: a star regex inside the capture — an approved simple shape.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq4/{id:.*}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  // Review H3: braced-regex path template with a fixed resource template, for the
                  // document-URI parse attribution.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq5/{id:.{1,10}}",
                      null,
                      0,
                      "{base}/id/fixed"),
                  // Turn 5 B1: an operator-only character-class regex - an approved simple shape.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq6/{id:[?]}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  // Turn 5 B1: an operator-only percent regex - an approved simple shape.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq7/{id:%}",
                      null,
                      0,
                      "{base}/id/{id}2F"),
                  // Turn 5: alternation, anchors, an empty alternative and a restrictive class -
                  // all clear whole-segment single-capture shapes, dictionary-independent.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq8/{id:a|b}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq9/{id:^a$}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq10/{id:a|}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docq11/{id:[a-z]{3}}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  // Turn 5 H1 evidence: an encoded static template literal and a matrix-bearing
                  // static literal, each on the request shape probed to route on this stack.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc%25/{id}",
                      null,
                      0,
                      "{base}/id/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc;x=1/{id}",
                      null,
                      0,
                      "{base}/id/{id}"),
                  // Turn 6 M1: an encoded static literal. Probed on this stack: /doc/42 and
                  // /%64oc/42 do not match it (404), while the double-encoded /%2564oc/42 and
                  // /%2564oc/%3F route (200) — the claims in the tests are narrowed to the
                  // probed forms.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/%64oc/{id}",
                      null,
                      0,
                      "{base}/id/{id}"),
                  // Turn 7 B1: static wildcards whose self-spelling raw forms route (probed).
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docw2/a*/{id}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docw3/a?/{id}",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  // Turn 7 M2: a mixed capture+wildcard piece and a zero-width catch-all, both
                  // probed to route on this stack.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docm2/{id}*",
                      null,
                      0,
                      "{base}/id/{id}/tail"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/files2/{*path}",
                      null,
                      0,
                      "{base}/files{path}"),
                  // Turn 7 M1: trailing-slash forms, probed to answer 404/200 as Spring routes
                  // them (Spring 7 is strict about the trailing separator).
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docT/{id}/",
                      null,
                      0,
                      "{base}/id/{id}"),
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/docU/{id}",
                      null,
                      0,
                      "{base}/id/{id}")));
      return new WebAdapterConfiguration(List.of(example), List.of());
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    DescriptionCache descriptionCache() {
      return cache;
    }

    /** Stub that captures the resource it is asked to describe and answers a minimal graph. */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        LAST_RESOURCE.set(spResource);
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        graph.add(
            rdf.createIRI(capturedUri()),
            rdf.createIRI("http://example.org/p"),
            rdf.createLiteral("v"));
        return graph;
      };
    }

    /**
     * The Jena message converter {@code WebConfig} registers, declared directly because this slice
     * does not import {@code WebConfig} (which would import the project's {@code SecurityConfig}
     * and with it the security filter chain).
     */
    @Bean
    WebMvcConfigurer jenaMessageConverter() {
      return new WebMvcConfigurer() {
        @Override
        public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
          builder.addCustomConverter(new JenaModelHttpMessageConverter());
        }
      };
    }
  }

  /** Sets the server name of the request, as the servlet container would from the Host header. */
  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  /**
   * Restores the raw request target after MockMvc's builder percent-encoded it, so the handler is
   * exercised with the path exactly as a client sent it.
   */
  private static RequestPostProcessor rawUri(String uri) {
    return request -> {
      request.setRequestURI(uri);
      return request;
    };
  }

  /** The resource URI as the handler split it, reconstructed as namespace + pad + "/" + localid. */
  private static String capturedUri() {
    SpResource resource = TestApp.LAST_RESOURCE.get();
    return resource.namespace() + resource.pad() + "/" + resource.localid();
  }

  @BeforeEach
  void resetStubs() {
    cache.clear();
    TestApp.LAST_RESOURCE.set(null);
  }

  @Test
  void aDecodedQuestionMarkStaysInThePathComponentOfTheDocumentResource() throws Exception {
    // Red-first: the decoded map holds foo?bar, and the legacy fill spliced a literal ? into the
    // resource URI, reclassifying the tail as a query. The raw fill keeps %3F as path data and
    // the fixed #term suffix in the fragment component.
    mockMvc
        .perform(
            get("/doc/organisatie/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/doc/foo%3Fbar/42"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.namespace()).isEqualTo(BASE);
    assertThat(resource.pad()).isEqualTo("/id/foo%3Fbar");
    assertThat(resource.localid()).isEqualTo("42#term");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/foo%3Fbar/42#term");
    // The decoded @PathVariable map keeps its existing role in the SpResource variables.
    assertThat(resource.variables()).containsEntry("concept", "foo?bar");
  }

  @Test
  void theHexCaseOfTheRawValueIsPreservedOnTheCollection() throws Exception {
    // Red-first: the decoded map loses the lowercase hex of %3f; the raw fill keeps it.
    mockMvc
        .perform(
            get("/collection/organisatie/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/collection/foo%3fbar/42"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.resourceType()).isEqualTo("collection");
    assertThat(resource.pad()).isEqualTo("/id/foo%3fbar");
    assertThat(resource.localid()).isEqualTo("42");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/foo%3fbar/42");
  }

  @Test
  void aQuantifiedRegexTemplateKeepsTheRawPercentOffTheTemplateBoundary() throws Exception {
    // The review counterexample through the whole seam: template /docq2/{id:.{1,10}}, raw
    // /docq2/%25, resource {base}/id/{id}2F. The route match decodes %25 to % and matches the
    // regex; the legacy fill spliced the decoded % against the template's literal 2F into %2F.
    // The raw fill keeps %25 and the template's 2F separate, giving %252F.
    mockMvc
        .perform(
            get("/docq2/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq2/%25"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.namespace()).isEqualTo(BASE);
    assertThat(resource.pad()).isEqualTo("/id");
    assertThat(resource.localid()).isEqualTo("%252F");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%252F");
    assertThat(resource.variables()).containsEntry("id", "%");
  }

  @Test
  void anEncodedSolidusStaysDataInsideItsOneSegmentEndToEnd() throws Exception {
    // Docs-review edge case: %2F is not a raw separator, so the route match and the alignment
    // both keep a%2Fb in one piece; the raw fill keeps it as data inside the one segment, where
    // the legacy decoded fill spliced a literal / and changed the pad/localid structure.
    mockMvc
        .perform(
            get("/doc/organisatie/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/doc/a%2Fb/42"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id/a%2Fb");
    assertThat(resource.localid()).isEqualTo("42#term");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/a%2Fb/42#term");
    assertThat(resource.variables()).containsEntry("concept", "a/b");
  }

  @Test
  void aComplexShapeKeepsTheLegacyBehaviourEndToEnd() throws Exception {
    // Residual pin: {a}-{b} is not an approved simple shape, so the legacy decoded fill answers,
    // byte-identical to the behaviour before the follow-up (passes on that code too).
    mockMvc
        .perform(
            get("/docm/42-x")
                .with(serverName("data.example.org"))
                .with(rawUri("/docm/4%32-x"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id/42");
    assertThat(resource.localid()).isEqualTo("x");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/42/x");
    assertThat(resource.variables()).containsEntry("a", "42").containsEntry("b", "x");
  }

  @Test
  void aDangerousValueInAComplexShapeKeepsTheLegacyBehaviourWithoutAnyRefusal() throws Exception {
    // Residual pin, dangerous value included: the route match decodes %3F-x to ?-x and captures
    // a=?, b=x; the legacy fill splices the decoded ? into the resource URI exactly as before the
    // follow-up — the tail is reclassified as a query — and no new refusal class exists.
    mockMvc
        .perform(
            get("/docm/42-x")
                .with(serverName("data.example.org"))
                .with(rawUri("/docm/%3F-x"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id");
    assertThat(resource.localid()).isEqualTo("?/x");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/?/x");
  }

  @Test
  void aFormatSuffixIsStrippedBeforeTheAlignment() throws Exception {
    // Preservation of the TenantFilter seam: the raw request target arrives with the format
    // suffix, the filter strips it, and the alignment runs on the stripped path.
    mockMvc
        .perform(
            get("/doc/organisatie/42.ttl")
                .with(serverName("data.example.org"))
                .with(rawUri("/doc/foo%3Fbar/42.ttl")))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id/foo%3Fbar");
    assertThat(resource.localid()).isEqualTo("42#term");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/foo%3Fbar/42#term");
  }

  @Test
  void aStaticWildcardRouteKeepsTheLegacyBehaviourEndToEnd() throws Exception {
    // Review B1, real routed regression: /docwild/a?/{id} routes GET /docwild/ab/42 with id=42
    // (? is a one-character wildcard). The template keeps the legacy fill - byte-identical to
    // HEAD - and no alignment exception is thrown for this valid client input.
    mockMvc
        .perform(
            get("/docwild/ab/42")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id");
    assertThat(resource.localid()).isEqualTo("42");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/42");
    assertThat(resource.variables()).containsEntry("id", "42");
  }

  @Test
  void aQuantifiedRegexTemplateKeepsTheRawQuestionMarkEndToEnd() throws Exception {
    // Review H1, the exact required case through the whole seam: /docq3/{id:.{1,10}}, raw
    // /docq3/%3F, resource {base}/id/{id}/tail. The route match decodes %3F to ? and matches;
    // the raw fill keeps %3F as path data and the fixed /tail suffix in the path component.
    mockMvc
        .perform(
            get("/docq3/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq3/%3F"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id/%3F");
    assertThat(resource.localid()).isEqualTo("tail");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%3F/tail");
    assertThat(resource.variables()).containsEntry("id", "?");
  }

  @Test
  void aStarRegexTemplateKeepsTheRawQuestionMarkEndToEnd() throws Exception {
    // Review H1: {id:.*} is an approved simple shape and must raw-fill, not fall to the legacy
    // decoded fill (which would splice a literal ? into the resource URI).
    mockMvc
        .perform(
            get("/docq4/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq4/%3F"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id/%3F");
    assertThat(resource.localid()).isEqualTo("tail");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%3F/tail");
  }

  @Test
  void aBracedRegexPathTemplateKeepsTheClientParseAttributionEndToEnd() throws Exception {
    // Review H3, handler-seam evidence (no claim about connector or firewall reachability): the
    // raw request target carries a literal >, the resource template is fixed so the resource URI
    // still parses, and the document URI does not. The brace-aware document skeleton parses, so
    // the existing 400 invalid-request attribution answers - not a 500 from a broken skeleton.
    mockMvc
        .perform(
            get("/docq5/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq5/a>b"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(
            jsonPath("$.detail")
                .value("The request path contains a character that is not valid in a URI."));
    // Refused before any data access: the use case never saw a resource.
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();
  }

  @Test
  void aCharacterClassQuestionMarkRegexTemplateKeepsTheRawQuestionMarkEndToEnd() throws Exception {
    // Turn 5 B1 counterexample through the whole seam: /docq6/{id:[?]}, raw /docq6/%3F, resource
    // {base}/id/{id}/tail. The route match decodes %3F to ? and matches the class; the raw fill
    // keeps %3F as path data and the fixed /tail suffix in the path component.
    mockMvc
        .perform(
            get("/docq6/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq6/%3F"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id/%3F");
    assertThat(resource.localid()).isEqualTo("tail");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%3F/tail");
    assertThat(resource.variables()).containsEntry("id", "?");
  }

  @Test
  void aPercentRegexTemplateKeepsTheRawPercentOffTheBoundaryEndToEnd() throws Exception {
    // Turn 5 B1 counterexample through the whole seam: /docq7/{id:%}, raw /docq7/%25, resource
    // {base}/id/{id}2F. The raw fill keeps %25 and the template's literal 2F separate (%252F),
    // where the legacy fill spliced the decoded % against 2F into %2F.
    mockMvc
        .perform(
            get("/docq7/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq7/%25"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id");
    assertThat(resource.localid()).isEqualTo("%252F");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%252F");
    assertThat(resource.variables()).containsEntry("id", "%");
  }

  @Test
  void anAlternationRegexTemplateKeepsTheRawSpellingEndToEnd() throws Exception {
    // Turn 5, real routed request: {id:a|b} routes raw %61 (decoded a) and raw-fills it.
    mockMvc
        .perform(
            get("/docq8/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq8/%61"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%61/tail");
    assertThat(resource.variables()).containsEntry("id", "a");
  }

  @Test
  void anAnchoredRegexTemplateRoutesAndFillsEndToEnd() throws Exception {
    // Turn 5, real routed request: {id:^a$} routes /docq9/a and fills it.
    mockMvc
        .perform(
            get("/docq9/a").with(serverName("data.example.org")).header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/a/tail");
    assertThat(resource.variables()).containsEntry("id", "a");
  }

  @Test
  void anEmptyAlternativeRegexTemplateKeepsTheRawSpellingEndToEnd() throws Exception {
    // Turn 5, real routed request: {id:a|} routes raw %61 (decoded a) and raw-fills it.
    mockMvc
        .perform(
            get("/docq10/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq10/%61"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%61/tail");
    assertThat(resource.variables()).containsEntry("id", "a");
  }

  @Test
  void aRestrictiveRegexTemplateKeepsTheRawSpellingEndToEnd() throws Exception {
    // Turn 5, real routed request: {id:[a-z]{3}} routes raw %61bc (decoded abc) and raw-fills it.
    mockMvc
        .perform(
            get("/docq11/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docq11/%61bc"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%61bc/tail");
    assertThat(resource.variables()).containsEntry("id", "abc");
  }

  @Test
  void anEncodedStaticTemplateLiteralRoutesItsLiveShapeEndToEnd() throws Exception {
    // Turn 5 H1 evidence, real routed request: the template /doc%25/{id} routes /doc%2525/42 on
    // this stack (probed), because Spring compares the request piece's decoded value doc%25
    // against the static text as written. The alignment mirrors that comparison, so the handler
    // seam answers 200 with the exactly reconstructed resource - no 500.
    mockMvc
        .perform(
            get("/doc/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/doc%2525/42"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/42");
    assertThat(resource.variables()).containsEntry("id", "42");
  }

  @Test
  void aMatrixBearingStaticTemplateLiteralRoutesViaAnEncodedSemicolonEndToEnd() throws Exception {
    // Turn 5 H1 evidence, real routed request: /doc;x=1/{id} routes /doc%3Bx=1/42 on this stack
    // (probed) - the encoded semicolon is data, so the decoded piece equals the static text as
    // written - and the handler seam answers 200 with the exactly reconstructed resource.
    mockMvc
        .perform(
            get("/doc/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/doc%3Bx=1/42"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/42");
    assertThat(resource.variables()).containsEntry("id", "42");
  }

  @Test
  void anEncodedStaticLiteralRoutesTheDoubleEncodedFormEndToEnd() throws Exception {
    // Turn 6 M1, real routed request (probed): the template /%64oc/{id} routes the
    // double-encoded /%2564oc/42, because Spring compares the request piece's decoded value
    // (%64oc) against the static text as written. The handler seam answers 200 with the exactly
    // reconstructed resource.
    mockMvc
        .perform(
            get("/doc/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/%2564oc/42"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/42");
    assertThat(resource.variables()).containsEntry("id", "42");
  }

  @Test
  void anEncodedStaticLiteralWithADangerousCaptureKeepsTheRawSpellingEndToEnd() throws Exception {
    // Turn 6 M1, real routed request (probed): /%2564oc/%3F routes with the decoded id ?; the
    // raw fill keeps %3F as path data, where the legacy fill would splice a literal ? into the
    // resource URI. Red-first: fails on the pre-follow-up code.
    mockMvc
        .perform(
            get("/doc/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/%2564oc/%3F"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/%3F");
    assertThat(resource.variables()).containsEntry("id", "?");
  }

  @Test
  void theseProbedFormsDoNotMatchTheEncodedStaticLiteral() throws Exception {
    // Turn 6 M1, narrowed claim: of the probed request forms against /%64oc/{id}, /doc/42 and
    // /%64oc/42 answer 404 (the double-encoded /%2564oc/... forms route - see the tests above).
    // No claim is made about forms that were not probed.
    mockMvc
        .perform(
            get("/doc/42").with(serverName("data.example.org")).header("Accept", "text/turtle"))
        .andExpect(status().isNotFound());
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();

    mockMvc
        .perform(
            get("/doc/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/%64oc/42"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isNotFound());
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();
  }

  @Test
  void aSelfSpellingStaticWildcardKeepsTheLegacyFillEndToEnd() throws Exception {
    // Turn 7 B1, real routed request (probed): /docw2/a*/%3F routes with id=? — the raw piece
    // spells the wildcard template piece verbatim. The independent static-wildcard check proves
    // complex, so the legacy fill answers, byte-identical to HEAD (passes on the pre-follow-up
    // code too).
    mockMvc
        .perform(
            get("/docw2/ab/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docw2/a*/%3F"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/?/tail");
    assertThat(resource.variables()).containsEntry("id", "?");
  }

  @Test
  void anEncodedSelfSpellingStaticWildcardKeepsTheLegacyFillEndToEnd() throws Exception {
    // Turn 7 B1, real routed request (probed): /docw2/a%2A/%3F routes with id=? — the encoded
    // self-spelling variant. Legacy fill, byte-identical to HEAD.
    mockMvc
        .perform(
            get("/docw2/ab/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docw2/a%2A/%3F"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/?/tail");
    assertThat(resource.variables()).containsEntry("id", "?");
  }

  @Test
  void aSelfSpellingQuestionWildcardKeepsTheLegacyFillEndToEnd() throws Exception {
    // Turn 7 B1, real routed request (probed): /docw3/a%3F/%3F routes with id=? against the
    // template /docw3/a?/{id}. Legacy fill, byte-identical to HEAD.
    mockMvc
        .perform(
            get("/docw3/ab/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docw3/a%3F/%3F"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/?/tail");
    assertThat(resource.variables()).containsEntry("id", "?");
  }

  @Test
  void anOrdinaryStaticWildcardMatchKeepsItsBehaviorEndToEnd() throws Exception {
    // Preservation: an ordinary wildcard match (raw piece ab against template a*) keeps its
    // existing behavior — legacy fill with the decoded value, byte-identical to HEAD.
    mockMvc
        .perform(
            get("/docw2/ab/42")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/42/tail");
    assertThat(resource.variables()).containsEntry("id", "42");
  }

  @Test
  void aMixedCaptureWildcardKeepsTheLegacyFillEndToEnd() throws Exception {
    // Turn 7 M2, real routed request (probed): /docm2/%3F routes against /docm2/{id}* with the
    // capture spanning the whole piece — the independent outer-structure check still proves
    // complex and the legacy fill answers, byte-identical to HEAD.
    mockMvc
        .perform(
            get("/docm2/42")
                .with(serverName("data.example.org"))
                .with(rawUri("/docm2/%3F"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/id/?/tail");
    assertThat(resource.variables()).containsEntry("id", "?");
  }

  @Test
  void aZeroWidthCatchAllKeepsTheLegacyFillEndToEnd() throws Exception {
    // Turn 7 M2, real routed request (probed): /files2/ routes against /files2/{*path} with
    // path=/ — the zero-width catch-all. Legacy fill, byte-identical to HEAD.
    mockMvc
        .perform(
            get("/files2/x")
                .with(serverName("data.example.org"))
                .with(rawUri("/files2/"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(capturedUri()).isEqualTo(BASE + "/files/");
    assertThat(resource.variables()).containsEntry("path", "/");
  }

  @Test
  void trailingSlashFormsAnswerAsSpringRoutesThem() throws Exception {
    // Turn 7 M1, real routed requests (probed): Spring 7 is strict about the trailing separator.
    // /docT/42 does not match the template /docT/{id}/ (404, handler never invoked), /docT/42/
    // matches it (200), /docU/42/ does not match /docU/{id} (404), /docU/42 matches (200).
    mockMvc
        .perform(
            get("/docT/42").with(serverName("data.example.org")).header("Accept", "text/turtle"))
        .andExpect(status().isNotFound());
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();

    mockMvc
        .perform(
            get("/docT/42/").with(serverName("data.example.org")).header("Accept", "text/turtle"))
        .andExpect(status().isOk());
    assertThat(capturedUri()).isEqualTo(BASE + "/id/42");
    assertThat(TestApp.LAST_RESOURCE.get().variables()).containsEntry("id", "42");

    TestApp.LAST_RESOURCE.set(null);
    mockMvc
        .perform(
            get("/docU/42/").with(serverName("data.example.org")).header("Accept", "text/turtle"))
        .andExpect(status().isNotFound());
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();

    mockMvc
        .perform(
            get("/docU/42").with(serverName("data.example.org")).header("Accept", "text/turtle"))
        .andExpect(status().isOk());
    assertThat(capturedUri()).isEqualTo(BASE + "/id/42");
    assertThat(TestApp.LAST_RESOURCE.get().variables()).containsEntry("id", "42");
  }

  @Test
  void anOrdinaryRequestIsUnchanged() throws Exception {
    // Preservation: without percent-encoding the raw values equal the decoded ones, so the
    // ordinary path-template response is byte-identical, fixed suffix included.
    mockMvc
        .perform(
            get("/doc/organisatie/42")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());

    SpResource resource = TestApp.LAST_RESOURCE.get();
    assertThat(resource).isNotNull();
    assertThat(resource.pad()).isEqualTo("/id/organisatie");
    assertThat(resource.localid()).isEqualTo("42#term");
    assertThat(capturedUri()).isEqualTo(BASE + "/id/organisatie/42#term");
    assertThat(resource.variables()).containsEntry("concept", "organisatie");
  }
}
