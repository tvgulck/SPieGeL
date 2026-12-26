package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 093 phase 1 (ADR 0121): a document endpoint with the {@code uri-parameter} resolver
 * describes the resource URI from a single {@code uri} query parameter, checked against the
 * endpoint's {@code accept} allowlist before any data access; every violation answers the existing
 * {@code 400} {@code invalid-request} problem; a path-template endpoint on the same tenant is
 * unchanged and ignores the {@code uri} parameter. The use-case stub captures the {@link
 * SpResource} it receives, so each test can assert the exact resource URI that reached the
 * application layer.
 *
 * <p>MockMvc's {@code .param(...)} sets the already-decoded parameter value, which is exactly the
 * resolver's contract: the servlet has decoded the query parameter once and the resulting string is
 * the resource URI as sent, still percent-encoded. Such a test cannot show two different <em>wire
 * </em> encodings, so the last tests put raw query strings on the request instead.
 *
 * <p>Those wire-level tests pin situation 1 of the AC-1.3 amendment the product owner approved on
 * 2026-12-25 ("Alleen situatie 1"): two distinct raw wire encodings of the query string that the
 * container decodes once to the exact same {@code uri} string resolve to the same resource, share
 * one cache entry and carry the same non-null weak ETag for the same variant. The last two tests
 * pin the complementary situation 2 of the same amendment: two <em>different</em> once-decoded
 * strings — even when the allowlist comparison normalises them equal, as with {@code
 * HTTPS://DATA.EXAMPLE.ORG:443/id/42} versus {@code https://data.example.org/id/42} — remain
 * separate resources with two cache entries, two use-case calls and distinct non-null ETags, and
 * one string's tag never answers the other string's conditional request with {@code 304}. No other
 * normalisation form is pinned. AC-1.3 itself stays unticked in spec 093 pending parent
 * verification (focused/full reactor and independent review).
 */
@SpringBootTest(
    classes = UriParameterResolverIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class UriParameterResolverIntegrationTest {

  private static final String INVALID_REQUEST_TYPE =
      "https://w3id.org/spiegel/problem/invalid-request";
  private static final String NOT_FOUND_TYPE = "https://w3id.org/spiegel/problem/not-found";

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String DESCRIBE = "/describe";

  /** The Cache-Control every public 200 description carries (ADR 0020), as on every endpoint. */
  private static final String CACHE_CONTROL = "public, max-age=0, must-revalidate";

  @Autowired private MockMvc mockMvc;

  /** The in-memory cache the handlers serve from, reset between tests. */
  private static final StubDescriptionCache cache = new StubDescriptionCache();

  private static EndpointConfiguration endpoint(
      String path, String resource, EndpointConfiguration.Resolver resolver, List<String> accept) {
    return endpoint(path, resource, resolver, accept, List.of());
  }

  private static EndpointConfiguration endpoint(
      String path,
      String resource,
      EndpointConfiguration.Resolver resolver,
      List<String> accept,
      List<String> profiles) {
    return new EndpointConfiguration(
        EndpointConfiguration.Kind.DOCUMENT,
        path,
        null,
        0,
        resource,
        profiles,
        "default",
        null,
        null,
        EndpointConfiguration.DESCRIBES_RESOURCE,
        null,
        resolver,
        accept);
  }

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
    ContentNegotiationProblemHandler.class,
    WebConfig.class
  })
  static class TestApp {

    static final AtomicReference<SpResource> LAST_RESOURCE = new AtomicReference<>();

    /** The number of times the stub use case was called, reset between tests. */
    static final AtomicInteger USECASE_CALLS = new AtomicInteger();

    /**
     * The presented URI the stub models as absent at every level, and the one it models as present
     * only above the public caller's level (AC-6.1); both {@code null} outside the not-visible
     * test. The stub models these data states; it is not a store and runs no level-scoped query.
     */
    static final AtomicReference<String> ABSENT_URI = new AtomicReference<>();

    static final AtomicReference<String> INTERNAL_ONLY_URI = new AtomicReference<>();

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  // The shipped path-template shape: unchanged by feature 093.
                  endpoint(
                      "/doc/{concept}/{id}",
                      "{base}/id/{concept}/{id}",
                      EndpointConfiguration.Resolver.PATH_TEMPLATE,
                      List.of()),
                  // The uri-parameter endpoint of ADR 0121: no resource template, an allowlist.
                  // The extra offered profile makes the request's own _profile observable
                  // (AC-3.3); requests that name no profile keep the default, as before.
                  endpoint(
                      DESCRIBE,
                      null,
                      EndpointConfiguration.Resolver.URI_PARAMETER,
                      List.of(BASE + "/id/", "https://foreign.example.org/"),
                      List.of("summary"))));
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

    /**
     * Stub that captures the resource it is asked to describe and answers a minimal graph; a URI
     * containing {@code unknown} raises the {@link ResourceNotFoundException} the real use case
     * raises when the store finds no resource. So do the URI held in {@link #ABSENT_URI} (modelled
     * absent at every level) and the one held in {@link #INTERNAL_ONLY_URI} when the caller's level
     * is not internal (modelled present only above the caller's level): the stub raises the same
     * not-found for both modelled states (AC-6.1, NFR-SEC-07). This is web-layer evidence only —
     * the stub is not a store and runs no level-scoped query.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        USECASE_CALLS.incrementAndGet();
        LAST_RESOURCE.set(spResource);
        String uri = capturedUri();
        if (uri.contains("unknown")
            || uri.equals(ABSENT_URI.get())
            || (uri.equals(INTERNAL_ONLY_URI.get())
                && !"internal".equals(userContext.accessLevel()))) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        graph.add(
            rdf.createIRI(uri),
            rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
            rdf.createLiteral("Resource", "nl"));
        return graph;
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
   * Sets the caller's access level and {@link UserContext} on the request, as the {@link
   * AuthenticationFilter} would for an authenticated caller; the handler reads both attributes.
   */
  private static RequestPostProcessor accessLevel(String level) {
    return request -> {
      request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, level);
      request.setAttribute(
          AuthenticationFilter.USER_CONTEXT_ATTRIBUTE,
          UserContext.of("jane", Set.of("beheerder"), level));
      return request;
    };
  }

  /** The problem response's {@code instance} value, or {@code null} when the body has none. */
  private static final Pattern INSTANCE_PATTERN =
      Pattern.compile("\"instance\"\\s*:\\s*\"([^\"]*)\"");

  private static String instanceOf(String body) {
    Matcher matcher = INSTANCE_PATTERN.matcher(body);
    return matcher.find() ? matcher.group(1) : null;
  }

  /**
   * Masks the per-request {@code instance} UUID of a problem response (FR-4): it is random per
   * request and carries no existence information, so two 404 answers are compared on the rest of
   * the body.
   */
  private static String maskInstance(String body) {
    return body.replaceAll(
        "\"instance\"\\s*:\\s*\"urn:uuid:[^\"]*\"", "\"instance\":\"urn:uuid:<request-id>\"");
  }

  /** The resource URI as the handler split it, reconstructed as namespace + pad + "/" + localid. */
  private static String capturedUri() {
    SpResource resource = TestApp.LAST_RESOURCE.get();
    return resource.namespace() + resource.pad() + "/" + resource.localid();
  }

  @BeforeEach
  void resetStubs() {
    // The cache and the capture are shared by all tests of the one application context; without a
    // reset a earlier test's cached description would answer this test's request without the use
    // case ever seeing it.
    cache.clear();
    TestApp.LAST_RESOURCE.set(null);
    TestApp.USECASE_CALLS.set(0);
    TestApp.ABSENT_URI.set(null);
    TestApp.INTERNAL_ONLY_URI.set(null);
  }

  @Test
  void aPathTemplateEndpointIsUnchanged() throws Exception {
    mockMvc
        .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isOk());
    assertThat(capturedUri()).isEqualTo(BASE + "/id/organisatie/42");
  }

  @Test
  void aUriWithinTheAllowlistIsDescribed() throws Exception {
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", "https://foreign.example.org/thing/1")
                .accept("text/turtle"))
        .andExpect(status().isOk());
    assertThat(capturedUri()).isEqualTo("https://foreign.example.org/thing/1");
  }

  @Test
  void aUriOutsideTheAllowlistIsRefused() throws Exception {
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", "https://evil.example.org/x")
                .accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.status").value(400));
    // Refused before any data access: the use case never saw a resource.
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();
  }

  @Test
  void anEncodedSlashDoesNotBypassTheAllowlist() throws Exception {
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", "https://data.example.org/id%2Fother")
                .accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE));
    // Refused before any data access: the use case never saw a resource.
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();
  }

  @Test
  void schemeAndHostCaseAndDefaultPortAreNormalised() throws Exception {
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", "HTTPS://DATA.EXAMPLE.ORG:443/id/42")
                .accept("text/turtle"))
        .andExpect(status().isOk());
  }

  @Test
  void aBareAuthorityWithoutAPathIsRefused() throws Exception {
    // The namespace/pad/localid split cannot represent a URI without a path slash; the resolver
    // refuses it as a client error (400) instead of letting the split fail with a 500.
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", "https://foreign.example.org")
                .accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE));
    // Refused before any data access: the use case never saw a resource.
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();
  }

  @Test
  void aRepeatedUriIsRefused() throws Exception {
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", BASE + "/id/42", BASE + "/id/43")
                .accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE));
    // Refused before any data access: the use case never saw a resource.
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();
  }

  @Test
  void aMissingUriIsRefused() throws Exception {
    mockMvc
        .perform(get(DESCRIBE).with(serverName("data.example.org")).accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE));
    // Refused before any data access: the use case never saw a resource.
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();
  }

  @Test
  void aListParameterCombinationIsRefused() throws Exception {
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", BASE + "/id/42")
                .param("_page", "2")
                .accept("text/turtle"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE));
    // Refused before any data access: the use case never saw a resource.
    assertThat(TestApp.LAST_RESOURCE.get()).isNull();
  }

  @Test
  void aUriOnAPathTemplateEndpointIsIgnored() throws Exception {
    mockMvc
        .perform(
            get(DOCUMENT)
                .with(serverName("data.example.org"))
                .param("uri", "https://evil.example.org/x")
                .accept("text/turtle"))
        .andExpect(status().isOk());
    assertThat(capturedUri()).isEqualTo(BASE + "/id/organisatie/42");
  }

  @Test
  void aFragmentTermIsIndividuallyDescribable() throws Exception {
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", BASE + "/id/organisatie/42#term")
                .accept("text/turtle"))
        .andExpect(status().isOk());
    assertThat(capturedUri()).isEqualTo(BASE + "/id/organisatie/42#term");
  }

  @Test
  void anUnknownUriWithinTheAllowlistAnswers404() throws Exception {
    // AC-3.2/AC-6.1: an accepted URI that is absent from the data — here a fragment term, which
    // the server can see inside ?uri= unlike a request fragment — gives the same 404 as any
    // absent resource.
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", BASE + "/id/unknown#term")
                .accept("text/turtle"))
        .andExpect(status().isNotFound());
  }

  @Test
  void requestParametersKeepTheirMeaningAndAreNotPartOfTheResourceUri() throws Exception {
    // AC-3.3: the accepted URI's own query and fragment never collide with the request's own
    // parameters. The presented URI carries its own query — with parameter names of its own,
    // _format, _profile and lang among them — and a fragment; the request carries _format,
    // _profile and lang as its own parameters. The request's parameters keep their existing
    // meaning and none of them is absorbed into the resource URI, which stays exactly the
    // presented value, its own query and fragment included.
    String presented = BASE + "/id/organisatie/42?_format=inner&lang=inner&_profile=inner#term";
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", presented)
                .param("_format", "nt")
                .param("_profile", "summary")
                .param("lang", "en")
                .accept("text/turtle"))
        .andExpect(status().isOk())
        // The request's own _format decides the response format — not the URI's inner _format and
        // not the Accept header.
        .andExpect(content().contentTypeCompatibleWith("application/n-triples"))
        // The request's own _profile selects the offered profile — not the URI's inner _profile.
        .andExpect(header().string("Content-Profile", "summary"));
    assertThat(capturedUri()).isEqualTo(presented);
  }

  @Test
  void langKeepsItsMeaningOnAUriParameterRequest() throws Exception {
    // AC-3.3, the lang half: on an HTML answer the request's own lang parameter negotiates the
    // page language (FR-HTML-12), exactly as on a path-template endpoint. The presented URI
    // carries inner lang and _profile names of its own; the outer lang wins the negotiation and
    // the resource URI stays exactly the presented value, inner names included.
    String presented = BASE + "/id/organisatie/42?lang=inner&_profile=inner#term";
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", presented)
                .param("_format", "html")
                .param("lang", "en")
                .accept("text/html"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/html"))
        .andExpect(header().string("Content-Language", "en"));
    assertThat(capturedUri()).isEqualTo(presented);
  }

  @Test
  void anAbsentAndANotVisibleUriAnswerTheSame404ApartFromTheRequestInstance() throws Exception {
    // AC-6.1 (NFR-SEC-07), partial web-layer evidence only. The product owner amended the criterion
    // on 2026-12-25: absent and not-visible resources answer identical 404 problem responses EXCEPT
    // for the FR-4 per-request instance UUID, which remains random and unique per request. What
    // this
    // test pins at the web layer: for one and the same presented URI, the absent and the
    // not-visible
    // modelled data state answer the same status, problem type, title and detail — identical apart
    // from the request instance, with both instances asserted present and distinct before masking.
    // The stub models the two data states; it is not a store and runs no level-scoped query, so
    // this
    // is not end-to-end store evidence.
    String uri = BASE + "/id/organisatie/42";

    // Data state 1: the stub models the URI as absent at every level.
    TestApp.ABSENT_URI.set(uri);
    MvcResult absent =
        mockMvc
            .perform(
                get(DESCRIBE)
                    .with(serverName("data.example.org"))
                    .param("uri", uri)
                    .accept("text/turtle"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE))
            .andExpect(jsonPath("$.title").value("Not Found"))
            .andReturn();

    // Data state 2: the stub models the URI as present only above the caller's public level.
    TestApp.ABSENT_URI.set(null);
    TestApp.INTERNAL_ONLY_URI.set(uri);
    MvcResult notVisible =
        mockMvc
            .perform(
                get(DESCRIBE)
                    .with(serverName("data.example.org"))
                    .param("uri", uri)
                    .accept("text/turtle"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value(NOT_FOUND_TYPE))
            .andExpect(jsonPath("$.title").value("Not Found"))
            .andReturn();

    // Fixture control: at internal level the same URI is described, so the public 404 hides
    // existence above the caller's level rather than absence.
    mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .with(accessLevel("internal"))
                .param("uri", uri)
                .accept("text/turtle"))
        .andExpect(status().isOk());

    // Both responses carry their own FR-4 request instance, present and distinct...
    String absentBody = absent.getResponse().getContentAsString();
    String notVisibleBody = notVisible.getResponse().getContentAsString();
    String absentInstance = instanceOf(absentBody);
    String notVisibleInstance = instanceOf(notVisibleBody);
    assertThat(absentInstance).isNotNull();
    assertThat(notVisibleInstance).isNotNull();
    assertThat(notVisibleInstance).isNotEqualTo(absentInstance);

    // ...and identical apart from that instance: same status, type, title and detail.
    assertThat(maskInstance(notVisibleBody)).isEqualTo(maskInstance(absentBody));
  }

  /**
   * Puts a raw query string on the request verbatim and emulates the servlet container's one-time
   * query-parameter decode into the parameter map. MockMvc's builder delivers the literal URL query
   * value as the parameter without decoding it, so a wire-level test needs this seam: the
   * resolver's contract is the parameter value after the container decoded the query string once
   * (UTF-8, form semantics: {@code %XX} octets and {@code +}).
   */
  private static RequestPostProcessor wireQuery(String rawQuery) {
    return request -> {
      request.setQueryString(rawQuery);
      for (String pair : rawQuery.split("&")) {
        int equals = pair.indexOf('=');
        String name = equals < 0 ? pair : pair.substring(0, equals);
        String value = equals < 0 ? "" : pair.substring(equals + 1);
        request.setParameter(
            URLDecoder.decode(name, StandardCharsets.UTF_8),
            URLDecoder.decode(value, StandardCharsets.UTF_8));
      }
      return request;
    };
  }

  /** Performs a {@code GET} of the describe endpoint carrying the given raw query string wire. */
  private MvcResult describeWire(String wire) throws Exception {
    return mockMvc
        .perform(
            get(DESCRIBE + "?" + wire)
                .with(serverName("data.example.org"))
                .with(wireQuery(wire))
                .accept("text/turtle"))
        .andExpect(status().isOk())
        .andReturn();
  }

  /**
   * AC-1.3 characterization, identical-decoded-string subset: two distinct raw wire encodings of
   * the query string that the container decodes once to the exact same {@code uri} string resolve
   * to the same resource, share one cache entry and carry the same non-null weak ETag for the same
   * variant (media type {@code text/turtle}, default profile, public access level, the same tenant
   * configuration version and boot id). The control assertions prove the requests really carried
   * the two distinct wires verbatim and that the one-time decode put the one same string into both.
   */
  private void assertWirePairSharesCacheEntryAndETag(String wire1, String wire2, String decoded)
      throws Exception {
    assertThat(wire1).isNotEqualTo(wire2);
    MvcResult first = describeWire(wire1);
    MvcResult second = describeWire(wire2);
    // Control: the requests carried the two distinct wires verbatim...
    assertThat(first.getRequest().getQueryString()).isEqualTo(wire1);
    assertThat(second.getRequest().getQueryString()).isEqualTo(wire2);
    // ...and the one-time decode put the exact same uri string into both requests.
    assertThat(first.getRequest().getParameter("uri")).isEqualTo(decoded);
    assertThat(second.getRequest().getParameter("uri")).isEqualTo(decoded);
    // The same resolved resource reached the application layer (the split reconstructs it exactly).
    assertThat(capturedUri()).isEqualTo(decoded);
    // One cache entry for both wires: the second was a hit on the first wire's entry, so the use
    // case ran only once (the ADR 0020 second-identical-GET pattern).
    assertThat(TestApp.USECASE_CALLS.get()).isEqualTo(1);
    assertThat(cache.size()).isEqualTo(1);
    // The same non-null weak ETag for the same variant, and the public Cache-Control on both.
    String etag1 = first.getResponse().getHeader(HttpHeaders.ETAG);
    String etag2 = second.getResponse().getHeader(HttpHeaders.ETAG);
    assertThat(etag1).isNotNull().matches("W/\"[0-9a-f]{16}\"");
    assertThat(etag2).isNotNull().isEqualTo(etag1);
    assertThat(first.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo(CACHE_CONTROL);
    assertThat(second.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo(CACHE_CONTROL);
    // Cross-wire revalidation: the second wire alone, sent with the first wire's tag, is answered
    // 304 with that same tag and no body, without a query — the tag is computed from the resolved
    // resource and the variant, not from the wire encoding.
    MvcResult notModified =
        mockMvc
            .perform(
                get(DESCRIBE + "?" + wire2)
                    .with(serverName("data.example.org"))
                    .with(wireQuery(wire2))
                    .accept("text/turtle")
                    .header(HttpHeaders.IF_NONE_MATCH, etag1))
            .andExpect(status().isNotModified())
            .andExpect(header().string(HttpHeaders.ETAG, etag1))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL))
            .andReturn();
    assertThat(notModified.getResponse().getContentAsString()).isEmpty();
    assertThat(TestApp.USECASE_CALLS.get()).isEqualTo(1);
    assertThat(cache.size()).isEqualTo(1);
  }

  @Test
  void wireEncodingsThatDifferOnlyInHexCaseShareTheCacheEntryAndETag() throws Exception {
    // AC-1.3 subset: the two wires are distinct raw spellings (upper- versus lowercase hex) that
    // the container decodes once to the exact same uri string.
    assertWirePairSharesCacheEntryAndETag(
        "uri=https%3A%2F%2Fdata.example.org%2Fid%2F42",
        "uri=https%3a%2f%2fdata.example.org%2fid%2f42", "https://data.example.org/id/42");
  }

  @Test
  void aRawAndAFullyEncodedWireOfTheSameUriShareTheCacheEntryAndETag() throws Exception {
    // AC-1.3 subset: one wire leaves the URI raw, the other percent-encodes every reserved
    // character and even the unreserved digits; both decode once to the same uri string.
    assertWirePairSharesCacheEntryAndETag(
        "uri=https://data.example.org/id/42",
        "uri=https%3A%2F%2Fdata.example.org%2Fid%2F%34%32",
        "https://data.example.org/id/42");
  }

  @Test
  void wiresDecodingToTheSameStillEncodedUriShareTheCacheEntryAndETag() throws Exception {
    // AC-1.3 subset: the once-decoded string is itself still percent-encoded — the resolver
    // returns it verbatim (ADR 0031, decision 3) — and both wires decode once to exactly that
    // string, so the still-encoded spelling is the shared resolved resource.
    assertWirePairSharesCacheEntryAndETag(
        "uri=https%3A%2F%2Fdata.example.org%2Fid%2F%2536%2532",
        "uri=https://data.example.org/id/%2536%2532", "https://data.example.org/id/%36%32");
  }

  /**
   * Performs a {@code GET} of the describe endpoint with the given once-decoded {@code uri} value.
   */
  private MvcResult describeParam(String uri) throws Exception {
    return mockMvc
        .perform(
            get(DESCRIBE)
                .with(serverName("data.example.org"))
                .param("uri", uri)
                .accept("text/turtle"))
        .andExpect(status().isOk())
        .andReturn();
  }

  @Test
  void normalizedEquivalentButDifferentDecodedStringsKeepSeparateCacheEntriesAndETags()
      throws Exception {
    // AC-1.3 amendment (product owner, 2026-12-25, "Alleen situatie 1"), situation 2: two
    // once-decoded strings that differ — here only in scheme/host case and a default port, which
    // the allowlist comparison normalises equal — both pass that comparison (both 200) yet remain
    // separate resources: two cache entries, two use-case calls and distinct non-null ETags. Each
    // captured resource URI stays exactly the presented string, so the split keeps them apart. No
    // other normalisation form is pinned here.
    String upper = "HTTPS://DATA.EXAMPLE.ORG:443/id/42";
    String lower = "https://data.example.org/id/42";
    assertThat(upper).isNotEqualTo(lower);
    MvcResult first = describeParam(upper);
    assertThat(capturedUri()).isEqualTo(upper);
    MvcResult second = describeParam(lower);
    assertThat(capturedUri()).isEqualTo(lower);
    // Both strings passed the allowlist comparison, yet each was resolved and queried on its own:
    // two use-case calls and two cache entries, not one shared entry.
    assertThat(TestApp.USECASE_CALLS.get()).isEqualTo(2);
    assertThat(cache.size()).isEqualTo(2);
    // Distinct non-null weak ETags for the same variant (media type text/turtle, default profile,
    // public access level, same tenant configuration version and boot id): the resolved string is
    // part of the tag through the cache key.
    String etagUpper = first.getResponse().getHeader(HttpHeaders.ETAG);
    String etagLower = second.getResponse().getHeader(HttpHeaders.ETAG);
    assertThat(etagUpper).isNotNull().matches("W/\"[0-9a-f]{16}\"");
    assertThat(etagLower).isNotNull().matches("W/\"[0-9a-f]{16}\"");
    assertThat(etagUpper).isNotEqualTo(etagLower);
    assertThat(first.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo(CACHE_CONTROL);
    assertThat(second.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo(CACHE_CONTROL);
  }

  @Test
  void aConditionalRequestWithTheOtherNormalizedEquivalentStringsTagIsNotAnswered304()
      throws Exception {
    // AC-1.3 amendment (product owner, 2026-12-25, "Alleen situatie 1"), situation 2, the
    // revalidation half: one normalisation-equivalent string's tag must never answer the other
    // string's conditional request with 304 — the strings are different resources with different
    // cache keys, so the other string's tag does not match and the full 200 of the request's own
    // variant is answered from its own cache entry.
    String upper = "HTTPS://DATA.EXAMPLE.ORG:443/id/42";
    String lower = "https://data.example.org/id/42";
    String etagUpper = describeParam(upper).getResponse().getHeader(HttpHeaders.ETAG);
    String etagLower = describeParam(lower).getResponse().getHeader(HttpHeaders.ETAG);
    assertThat(etagUpper).isNotNull();
    assertThat(etagLower).isNotNull().isNotEqualTo(etagUpper);
    assertThat(TestApp.USECASE_CALLS.get()).isEqualTo(2);
    assertThat(cache.size()).isEqualTo(2);
    // The lower string's request carrying the upper string's tag: no match, so 200 with the lower
    // string's own tag and a full body — not an incorrect 304.
    MvcResult crossLower =
        mockMvc
            .perform(
                get(DESCRIBE)
                    .with(serverName("data.example.org"))
                    .param("uri", lower)
                    .accept("text/turtle")
                    .header(HttpHeaders.IF_NONE_MATCH, etagUpper))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ETAG, etagLower))
            .andReturn();
    assertThat(crossLower.getResponse().getContentAsString()).isNotEmpty();
    // The mirror image: the upper string's request carrying the lower string's tag.
    MvcResult crossUpper =
        mockMvc
            .perform(
                get(DESCRIBE)
                    .with(serverName("data.example.org"))
                    .param("uri", upper)
                    .accept("text/turtle")
                    .header(HttpHeaders.IF_NONE_MATCH, etagLower))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ETAG, etagUpper))
            .andReturn();
    assertThat(crossUpper.getResponse().getContentAsString()).isNotEmpty();
    // Neither conditional request re-ran the use case or created a third cache entry: each was
    // served from its own string's entry.
    assertThat(TestApp.USECASE_CALLS.get()).isEqualTo(2);
    assertThat(cache.size()).isEqualTo(2);
  }
}
