package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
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
import jakarta.servlet.FilterChain;
import jakarta.servlet.GenericServlet;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * Feature 092 (FR-META-02, ADR 0120): a caller at a level with a licence-per-level override sees
 * that licence — exactly one license Link header and the HTML footer — while public callers and
 * levels without an override keep the tenant default, and the default-facing dataset description
 * keeps the default for every caller.
 *
 * <p>Audit evidence (2026-12-25): the HTML error pages of an INTERNAL caller keep the override
 * footer and exactly one override licence Link — the tenant and level attributes survive
 * in-dispatch error rendering. Those error tests are ordinary MockMvc GETs through the
 * {@code @ControllerAdvice}/{@code @ExceptionHandler} path and the no-route fallback handler, not a
 * literal servlet container ERROR dispatch, which remains unmeasured: the application never calls
 * {@code sendError} and MockMvc (spring-test 7.0.11) cannot simulate a container ERROR dispatch
 * following a REQUEST dispatch on the same request. The same-URI {@code /.well-known/void} answer
 * carries equal NON-NULL weak ETags and {@code Cache-Control: public, max-age=0, must-revalidate}
 * across levels, on the override tenant and on the no-map baseline; the same document as HTML
 * carries different NON-NULL ETags per level with bodies equal after normalising only the footer
 * licence. No null==null comparison is used anywhere: every entity-tag assertion first proves a
 * successful status and a non-null header.
 *
 * <p>Licence review turn 7 (2026-12-25): the {@code /.well-known/void} error-response matrix row (a
 * 406 with an unservable {@code Accept} carries the resolved licence, not the default — red-first
 * evidence captured before the response-aware correction landed) and the mechanism-robustness
 * cases: the filter adds no failure path of its own with no root context, with a broken root
 * context, or in a standalone MockMvc, and applies the resolved licence when no handler was
 * selected.
 */
@SpringBootTest(
    classes = LicencePerLevelIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class LicencePerLevelIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String LICENCE_DEFAULT = "https://example.org/licence-default";
  private static final String LICENCE_INTERNAL = "https://example.org/licence-internal";
  private static final String ALTERNATE_LINK = "<https://example.org/a>; rel=\"alternate\"";
  private static final String MALFORMED_LICENCE_LINK =
      "<https://example.org/a> garbage; rel=\"license\"";
  private static final String ALTERNATE_THEN_LICENCE_LINK = ALTERNATE_LINK + "; rel=\"license\"";
  private static final String LICENCE_THEN_ALTERNATE_LINK =
      "<https://example.org/a>; rel=\"license\"; rel=\"alternate\"";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String DOCUMENT_2 = "/doc/organisatie/43";

  @Autowired private MockMvc mockMvc;
  @Autowired private WebAdapterConfiguration webAdapterConfiguration;
  @Autowired private LicenceLinkFilter licenceLinkFilter;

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
    WebConfig.class,
    LinkShapeAdvice.class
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
      TenantConfiguration nodefault =
          new TenantConfiguration(
              "nodefault",
              URI.create(BASE),
              "nodefault.example.org",
              null,
              List.of(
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
              null,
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
      // The no-map baseline: a tenant with the default licence but no licence-per-level map, so
      // every caller — INTERNAL included — resolves to the default.
      TenantConfiguration nomap =
          new TenantConfiguration(
              "nomap",
              URI.create(BASE),
              "nomap.example.org",
              null,
              List.of(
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
      // A tenant with a configured production REDIRECT endpoint: RedirectEndpointHandler answers
      // the production status and Location through the real chain (licence review turn 8).
      TenantConfiguration redirect =
          new TenantConfiguration(
              "redirect",
              URI.create(BASE),
              "redirect.example.org",
              null,
              List.of(
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.REDIRECT,
                      "/id/{concept}/{id}",
                      "{base}/doc/{concept}/{id}",
                      302,
                      null)),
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
      ;
      return new WebAdapterConfiguration(List.of(example, nodefault, nomap, redirect), List.of());
    }

    // Test-only PRE-HANDLE redirect injection: the interceptor preHandle reads the request
    // parameter "test-link-shape" and adds those Link values BEFORE the production handler/filter
    // chain runs (all required-B redirect shape cases use this via performRedirectWithShape). This
    // is deliberately NOT the ResponseBodyAdvice path — see LinkShapeAdvice below, which is used
    // only by the required-null VOID cases via performDefaultFacingNullLicenceWithShape.
    @Bean
    WebMvcConfigurer linkShapeInterceptor() {
      return new WebMvcConfigurer() {
        @Override
        public void addInterceptors(InterceptorRegistry registry) {
          registry.addInterceptor(
              new HandlerInterceptor() {
                @Override
                public boolean preHandle(
                    HttpServletRequest request, HttpServletResponse response, Object handler) {
                  String shape = request.getParameter("test-link-shape");
                  if (shape != null) {
                    for (String value : linkShapeValues(shape)) {
                      response.addHeader("Link", value);
                    }
                  }
                  return true;
                }
              });
        }
      };
    }

    @Bean
    DeploymentInfo deploymentInfo() {
      return new DeploymentInfo("test-boot");
    }

    @Bean
    be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache descriptionCache() {
      return new StubDescriptionCache();
    }

    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        // Only the two fixture resources exist; anything else is a 404, so the HTML error-path
        // tests exercise a real ResourceNotFoundException.
        if (!List.of("42", "43").contains(spResource.localid())) {
          throw new be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException(
              spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        graph.add(
            rdf.createIRI(BASE + "/id/organisatie/42"),
            rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label"),
            rdf.createLiteral("Organisatie 42", "nl"));
        return graph;
      };
    }
  }

  /**
   * Adds test Link values after ResponseEntity headers are copied, immediately before writing
   * (post-copy ResponseBodyAdvice, parameter "test-link-shape-advice"). Used ONLY by the
   * required-null VOID cases via performDefaultFacingNullLicenceWithShape; the required-B redirect
   * shape cases use the pre-handle interceptor instead (performRedirectWithShape) and never this
   * advice.
   */
  @ControllerAdvice
  static class LinkShapeAdvice implements ResponseBodyAdvice<Object> {
    @Override
    public boolean supports(
        MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
      return true;
    }

    @Override
    public Object beforeBodyWrite(
        Object body,
        MethodParameter returnType,
        MediaType contentType,
        Class<? extends HttpMessageConverter<?>> converterType,
        ServerHttpRequest request,
        ServerHttpResponse response) {
      if (request instanceof ServletServerHttpRequest servletRequest) {
        String shape = servletRequest.getServletRequest().getParameter("test-link-shape-advice");
        if (shape != null) {
          for (String value : linkShapeValues(shape)) {
            response.getHeaders().add("Link", value);
          }
        }
      }
      return body;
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

  /** The response body decoded as UTF-8 — the encoding the templates declare. */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  /** The number of occurrences of {@code token} in {@code text}. */
  private static int countOccurrences(String text, String token) {
    int count = 0;
    for (int i = text.indexOf(token); i >= 0; i = text.indexOf(token, i + token.length())) {
      count++;
    }
    return count;
  }

  /** The footer element of an HTML body, from {@code <footer} through {@code </footer>}. */
  private static String footerOf(String html) {
    int start = html.indexOf("<footer");
    int end = html.indexOf("</footer>");
    assertThat(start).as("the page carries a footer element").isGreaterThanOrEqualTo(0);
    assertThat(end).as("the footer element closes").isGreaterThan(start);
    return html.substring(start, end + "</footer>".length());
  }

  @Test
  void publicCallerGetsTheDefaultLicence() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT_2).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void internalCallerGetsTheOverrideExactlyOnce() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    assertThat(result.getResponse().getHeader("Cache-Control"))
        .isEqualTo("private, max-age=0, must-revalidate");
    assertThat(result.getResponse().getHeader("X-Robots-Tag")).isEqualTo("noindex");
  }

  @Test
  void internalCallerSeesTheOverrideInTheHtmlFooter() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .accept("text/html")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(result.getResponse().getContentAsString()).contains(LICENCE_INTERNAL);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void aLevelWithoutOverrideFallsBackToTheDefault() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT_2)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(
                        jwt()
                            .jwt(j -> j.subject("jan").claim("roles", List.of("domeinbeheerder")))))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void entityTagsDifferPerLevel() throws Exception {
    // Never null==null evidence: both requests must succeed and both ETags must be non-null
    // before the pairwise inequality means anything.
    MvcResult anonymous =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internal =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    String anonymousEtag = anonymous.getResponse().getHeader("ETag");
    String internalEtag = internal.getResponse().getHeader("ETag");
    assertThat(anonymousEtag).isNotNull();
    assertThat(internalEtag).isNotNull();
    assertThat(internalEtag).isNotEqualTo(anonymousEtag);
  }

  @Test
  void tenantWithoutDefaultGivesPublicNoHeaderAndInternalTheOverride() throws Exception {
    MvcResult anonymous =
        mockMvc
            .perform(
                get(DOCUMENT_2).with(serverName("nodefault.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(anonymous)).isEmpty();

    MvcResult internal =
        mockMvc
            .perform(
                get(DOCUMENT_2)
                    .with(serverName("nodefault.example.org"))
                    .accept("text/turtle")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(internal))
        .containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void theDatasetDescriptionKeepsTheDefaultForEveryCaller() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("data.example.org"))
                    .accept("text/turtle")
                    .with(internal()))
            .andExpect(status().isOk())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(result.getResponse().getContentAsString()).contains(LICENCE_DEFAULT);
  }

  @Test
  void internalCallerHtmlErrorPageKeepsTheOverrideFooterAndExactlyOneLink() throws Exception {
    // Audit evidence: an ordinary MockMvc GET covering the IN-DISPATCH error rendering — the
    // @ControllerAdvice/@ExceptionHandler path (ResourceNotFoundHandler -> HtmlErrorPages), not a
    // literal servlet container ERROR dispatch. An INTERNAL caller's HTML error page still
    // resolves the caller's level — the tenant and level attributes survive in-dispatch error
    // rendering — so the footer carries the override and the Link header carries exactly one
    // override licence link, never the default. A literal container ERROR dispatch remains
    // unmeasured: this application never calls sendError, and MockMvc (spring-test 7.0.11) cannot
    // simulate a container ERROR dispatch following a REQUEST dispatch on the same request.
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/organisatie/999")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/html"))
            .andExpect(status().isNotFound())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_INTERNAL).doesNotContain(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
    // The tenant attribute survived too: the error page is rendered in the tenant's negotiated
    // language.
    assertThat(result.getResponse().getHeader("Content-Language")).isNotBlank();
  }

  @Test
  void internalCallerHtmlNotFoundFallbackKeepsTheOverrideFooterAndExactlyOneLink()
      throws Exception {
    // The no-route fallback renders its 404 HTML in-dispatch through the same error machinery
    // (NotFoundFallbackHandler -> HtmlErrorPages) — again an ordinary MockMvc GET covering
    // in-dispatch rendering, not a literal container ERROR dispatch, which remains unmeasured (see
    // the class javadoc).
    MvcResult result =
        mockMvc
            .perform(
                get("/no/such/resource")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/html"))
            .andExpect(status().isNotFound())
            .andReturn();
    String body = bodyOf(result);
    assertThat(body).contains("<footer").contains(LICENCE_INTERNAL).doesNotContain(LICENCE_DEFAULT);
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void datasetDescriptionEtagsAndCacheControlAreEqualAndNonNullAcrossLevels() throws Exception {
    // AC-3.2/AC-5.3 evidence, measured — never null==null: the same-URI /.well-known/void answer is
    // configuration-built, so PUBLIC and INTERNAL get equal NON-NULL weak ETags and the same
    // Cache-Control: public, max-age=0, must-revalidate, with the default licence Link on both.
    MvcResult publicResult =
        mockMvc
            .perform(
                get("/.well-known/void").with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String publicEtag = publicResult.getResponse().getHeader("ETag");
    String internalEtag = internalResult.getResponse().getHeader("ETag");
    assertThat(publicEtag).isNotNull().startsWith("W/\"");
    assertThat(internalEtag).isNotNull().startsWith("W/\"");
    assertThat(internalEtag).isEqualTo(publicEtag);
    assertThat(publicResult.getResponse().getHeader("Cache-Control"))
        .isEqualTo("public, max-age=0, must-revalidate");
    assertThat(internalResult.getResponse().getHeader("Cache-Control"))
        .isEqualTo("public, max-age=0, must-revalidate");
    assertThat(licenceLinks(publicResult))
        .containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(licenceLinks(internalResult))
        .containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void datasetDescriptionNoMapBaselineKeepsEqualNonNullEtagsAndCacheControl() throws Exception {
    // The no-map baseline: without licence-per-level every caller resolves to the default, so the
    // same-URI VOID answer keeps equal NON-NULL weak ETags, the public Cache-Control and the
    // default licence Link for PUBLIC and INTERNAL alike.
    MvcResult publicResult =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("nomap.example.org"))
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("nomap.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String publicEtag = publicResult.getResponse().getHeader("ETag");
    String internalEtag = internalResult.getResponse().getHeader("ETag");
    assertThat(publicEtag).isNotNull().startsWith("W/\"");
    assertThat(internalEtag).isNotNull().startsWith("W/\"");
    assertThat(internalEtag).isEqualTo(publicEtag);
    assertThat(publicResult.getResponse().getHeader("Cache-Control"))
        .isEqualTo("public, max-age=0, must-revalidate");
    assertThat(internalResult.getResponse().getHeader("Cache-Control"))
        .isEqualTo("public, max-age=0, must-revalidate");
    assertThat(licenceLinks(publicResult))
        .containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
    assertThat(licenceLinks(internalResult))
        .containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void documentHtmlEtagsDifferPerLevelAndBodiesDifferOnlyInTheFooterLicence() throws Exception {
    // AC-5.1/AC-5.2 evidence, measured — never null==null: the same document as HTML carries
    // different NON-NULL weak ETags per level (the level is in the cache key), the public and
    // private Cache-Control of AC-5.2, and bodies that are equal once only the footer licence is
    // normalised — every occurrence of the licence URI sits inside the footer element.
    MvcResult publicResult =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    MvcResult internalResult =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String publicEtag = publicResult.getResponse().getHeader("ETag");
    String internalEtag = internalResult.getResponse().getHeader("ETag");
    assertThat(publicEtag).isNotNull().startsWith("W/\"");
    assertThat(internalEtag).isNotNull().startsWith("W/\"");
    assertThat(internalEtag).isNotEqualTo(publicEtag);
    assertThat(publicResult.getResponse().getHeader("Cache-Control"))
        .isEqualTo("public, max-age=0, must-revalidate");
    assertThat(internalResult.getResponse().getHeader("Cache-Control"))
        .isEqualTo("private, max-age=0, must-revalidate");
    String publicBody = bodyOf(publicResult);
    String internalBody = bodyOf(internalResult);
    // The licence URI occurs only inside the footer element (as the link's href and its text), so
    // normalising it normalises only the footer licence — nothing else in the body may differ.
    assertThat(countOccurrences(footerOf(publicBody), LICENCE_DEFAULT)).isGreaterThanOrEqualTo(1);
    assertThat(countOccurrences(publicBody, LICENCE_DEFAULT))
        .isEqualTo(countOccurrences(footerOf(publicBody), LICENCE_DEFAULT));
    assertThat(countOccurrences(footerOf(internalBody), LICENCE_INTERNAL))
        .isGreaterThanOrEqualTo(1);
    assertThat(countOccurrences(internalBody, LICENCE_INTERNAL))
        .isEqualTo(countOccurrences(footerOf(internalBody), LICENCE_INTERNAL));
    assertThat(internalBody.replace(LICENCE_INTERNAL, "LICENCE"))
        .isEqualTo(publicBody.replace(LICENCE_DEFAULT, "LICENCE"));
  }

  /** The example tenant of this fixture: tenant default licence A with an INTERNAL override B. */
  private TenantConfiguration exampleTenant() {
    return webAdapterConfiguration.tenants().stream()
        .filter(tenant -> tenant.matchHost().equals("data.example.org"))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void datasetDescriptionNotAcceptableErrorCarriesTheResolvedLicenceNotTheDefault()
      throws Exception {
    // Error-response matrix row for /.well-known/void (licence review turn 7): the dataset
    // description is default-facing, but an unservable Accept yields a 406 problem — an error
    // response, not the default-facing representation — so the INTERNAL caller's licence Link must
    // be the resolved override B, exactly once, never the tenant default A. Red-first evidence:
    // under the pre-handler default-facing classification the early default link survives and this
    // assertion fails with A; the response-aware correction must flip it to B.
    MvcResult result =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void datasetDescriptionNotAcceptableErrorPublicKeepsExactlyOneDefaultLicenceLink()
      throws Exception {
    // PUBLIC counterpart of the matrix row: resolved equals default, so the 406 keeps exactly one
    // default licence link — no duplicate, no override invented — before and after the
    // response-aware correction.
    MvcResult result =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("data.example.org"))
                    .accept("application/pdf"))
            .andExpect(status().isNotAcceptable())
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void licenceFilterAppliesTheResolvedLicenceWithNoRootContextAndNoSelectedHandler()
      throws Exception {
    // Mechanism robustness (licence review turn 7), red-first evidence: before the response-aware
    // correction this exact scenario — a valid tenant and level, a servlet context that publishes
    // no root application context, and no selected handler — failed inside the filter with an
    // IOException wrapping the missing root context ("Could not determine the winning route of the
    // request", captured in the red run). The response-aware correction removed the root lookup
    // entirely: it classifies from the dispatcher-set selected-handler attribute at commitment
    // time and answers "not default-facing" when no handler was selected, so the resolved licence
    // is applied and no failure path of the filter's own exists. This pins that selected-handler
    // fallback, with no root context published at all.
    MockServletContext servletContext = new MockServletContext();
    MockHttpServletRequest request = new MockHttpServletRequest(servletContext, "GET", "/probe");
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, exampleTenant());
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain(new NoOpServlet());
    assertThatNoException()
        .as("the licence filter adds no failure path of its own when no handler was selected")
        .isThrownBy(() -> licenceLinkFilter.doFilter(request, response, chain));
    // The equivalent selected-handler fallback: with no handler selected the response carries the
    // resolved licence, exactly once.
    assertThat(response.getHeaders("Link"))
        .containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void licenceFilterNeverConsultsABrokenRootContext() throws Exception {
    // The mapping-lookup exception case of licence review turn 7, red-first evidence: before the
    // response-aware correction, a published root context whose requestMappingHandlerMapping
    // failed the lookup made the filter throw an IOException wrapping that failure ("Could not
    // determine the winning route of the request", captured in the red run). The correction
    // removed the root lookup: the classification reads only the dispatcher-set selected-handler
    // attribute, so even a broken root context cannot create a failure path of the filter's own.
    // The test pins that irrelevance and, with no handler selected, the resolved-licence fallback.
    MockServletContext servletContext = new MockServletContext();
    StaticWebApplicationContext root = new StaticWebApplicationContext();
    root.setServletContext(servletContext);
    root.getBeanFactory()
        .registerSingleton("requestMappingHandlerMapping", new ThrowingHandlerMapping());
    root.refresh();
    servletContext.setAttribute(WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE, root);
    MockHttpServletRequest request = new MockHttpServletRequest(servletContext, "GET", "/probe");
    request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, exampleTenant());
    request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
    MockHttpServletResponse response = new MockHttpServletResponse();
    MockFilterChain chain = new MockFilterChain(new NoOpServlet());
    assertThatNoException()
        .as("a broken root context creates no failure path of the filter's own")
        .isThrownBy(() -> licenceLinkFilter.doFilter(request, response, chain));
    assertThat(response.getHeaders("Link"))
        .containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void licenceFilterAddsNoFailurePathInAStandaloneMockMvcWithAValidMapping() throws Exception {
    // The standalone MockMvc case with a valid mapping and a valid tenant: spring-test publishes a
    // stub root context on the servlet context, and the filter must add no failure path of its own
    // — the dispatcher answers the request normally and the selected handler (not default-facing)
    // carries the resolved licence, exactly once. This pins the selected-handler correction
    // end-to-end whatever lookup mechanism the correction uses.
    MockMvc standalone =
        MockMvcBuilders.standaloneSetup(new ProbeController())
            .addFilters(new TenantAndLevelFilter(exampleTenant()), licenceLinkFilter)
            .build();
    standalone
        .perform(get("/probe"))
        .andExpect(status().isOk())
        .andExpect(content().string("ok"))
        .andExpect(header().string("Link", "<" + LICENCE_INTERNAL + ">; rel=\"license\""));
  }

  /** A terminal servlet that answers nothing, leaving the response uncommitted. */
  private static final class NoOpServlet extends GenericServlet {
    @Override
    public void service(ServletRequest request, ServletResponse response) {}
  }

  /** A handler mapping whose lookup always fails — the mapping-lookup exception case. */
  private static final class ThrowingHandlerMapping extends RequestMappingHandlerMapping {
    @Override
    protected HandlerMethod getHandlerInternal(HttpServletRequest request) {
      throw new IllegalStateException("boom: mapping lookup failed");
    }
  }

  /** A minimal controller for the standalone MockMvc case. */
  @RestController
  static class ProbeController {
    @GetMapping("/probe")
    String probe() {
      return "ok";
    }
  }

  /** Sets the tenant and level attributes the way TenantFilter and AuthenticationFilter would. */
  private static final class TenantAndLevelFilter extends OncePerRequestFilter {
    private final TenantConfiguration tenant;

    TenantAndLevelFilter(TenantConfiguration tenant) {
      this.tenant = tenant;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
      request.setAttribute(TenantResolver.TENANT_ATTRIBUTE, tenant);
      request.setAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE, "INTERNAL");
      chain.doFilter(request, response);
    }
  }

  @Test
  void datasetDescriptionNotModifiedIsNotARedirectAndKeepsTheDefaultLicence() throws Exception {
    // Redirect/304 edge (licence review follow-up): 304 Not Modified is NOT a redirect — it
    // revalidates the same representation, so the handler-based classification still applies and
    // the default-facing /.well-known/void keeps the tenant default licence Link for the INTERNAL
    // caller — exactly one, never the override — consistent with the level-independent weak ETag
    // proved in datasetDescriptionEtagsAndCacheControlAreEqualAndNonNullAcrossLevels (the same
    // entity tag must not serve different licence links per level). A redirect status (301, 302,
    // 303, 307, 308) on the same route would carry the resolved override instead; the route
    // worker's resolver notModified test pins the same rule with mocks.
    MvcResult first =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String etag = first.getResponse().getHeader("ETag");
    assertThat(etag).isNotNull().startsWith("W/\"");
    MvcResult notModified =
        mockMvc
            .perform(
                get("/.well-known/void")
                    .with(serverName("data.example.org"))
                    .with(internal())
                    .accept("text/turtle")
                    .header("If-None-Match", etag))
            .andExpect(status().isNotModified())
            .andReturn();
    assertThat(notModified.getResponse().getHeader("ETag")).isEqualTo(etag);
    assertThat(licenceLinks(notModified))
        .containsExactly("<" + LICENCE_DEFAULT + ">; rel=\"license\"");
  }

  @Test
  void productionRedirectEndpointCarriesTheResolvedLicenceLink() throws Exception {
    // Real production redirect (licence review turn 8): a configured REDIRECT endpoint answered by
    // RedirectEndpointHandler through the real handler/filter chain — the production status and
    // Location, and exactly one resolved licence Link for the INTERNAL caller, never the tenant
    // default. A redirect status is never default-facing, whatever handler issued it. The test-only
    // sendRedirect interceptor evidence lives, separately labelled, in FrontPageIntegrationTest and
    // SparqlEffectiveQueryLicenceIntegrationTest.
    MvcResult result =
        mockMvc
            .perform(
                get("/id/organisatie/42").with(serverName("redirect.example.org")).with(internal()))
            .andExpect(status().isFound())
            .andExpect(header().string("Location", BASE + "/doc/organisatie/42"))
            .andReturn();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void asyncStartedRequestKeepsExactlyOneConsistentLicenceLink() throws Exception {
    // Async-started post-chain guard (licence review turn 8, re-verified against the idempotent
    // normalization), at the integration seam: a standalone MockMvc with a valid mapping and tenant
    // whose controller returns a Callable, driven through the real LicenceLinkFilter. While async
    // handling has started, the post-chain guard must NOT mutate the response — the async thread
    // owns it — so immediately after the initial dispatch no licence link has been written yet;
    // the correction then happens at the async thread's first write through the wrapper, and the
    // async dispatch itself is not re-filtered. Final answer: exactly one resolved licence Link,
    // never the default, never contradictory; no failure path of the filter's own. The route worker
    // covers the same guard at unit level.
    MockMvc standalone =
        MockMvcBuilders.standaloneSetup(new AsyncProbeController())
            .addFilters(new TenantAndLevelFilter(exampleTenant()), licenceLinkFilter)
            .build();
    MvcResult started =
        standalone.perform(get("/async")).andExpect(request().asyncStarted()).andReturn();
    // The guard skipped the post-chain correction while async handling had started: no licence
    // link has been written yet (this standalone chain has no TenantFilter early header).
    // Residual, explicitly NOT claimed correct (turn 9): an async request that completes with no
    // body write at all (measured with a Callable returning null: after asyncDispatch the status is
    // 200, the body empty, the response uncommitted at this Mock seam and NO licence link
    // normalized — no commitment point ever fires, the post-chain guard skips while async is
    // started, and the async dispatch is not re-filtered). The filter has no AsyncListener /
    // onComplete completion-aware normalization, so in the full chain (with TenantFilter) the early
    // default link would remain un-normalized on such a response. No production handler completes
    // an async request without writing a body — every production answer is synchronous or writes a
    // body — so this no-body async completion is documented here as an unsupported residual rather
    // than claimed correct.
    assertThat(started.getResponse().getHeaders("Link")).isEmpty();
    standalone
        .perform(asyncDispatch(started))
        .andExpect(status().isOk())
        .andExpect(content().string("ok"))
        .andExpect(header().string("Link", "<" + LICENCE_INTERNAL + ">; rel=\"license\""));
  }

  /** A controller whose answer completes asynchronously, for the async-started guard case. */
  @RestController
  static class AsyncProbeController {
    @GetMapping("/async")
    Callable<String> async() {
      return () -> "ok";
    }
  }

  static List<String> linkShapeValues(String shape) {
    return switch (shape) {
      case "combined" ->
          List.of(
              "<https://example.org/meta>; rel=\"describedby\", <https://example.org/old-licence>;"
                  + " rel=\"license\"");
      case "alternate-license" ->
          List.of(
              "<https://example.org/void.ttl>; rel=\"alternate\"; type=\"text/turtle\"",
              "<https://example.org/old-licence>; rel=\"license\"");
      case "multirel" ->
          List.of(
              "<https://example.org/a>; rel=\"alternate\", <https://example.org/b>;"
                  + " rel=\"describedby\"");
      case "unquoted" -> List.of("<https://example.org/old-licence>; rel=license");
      case "nospace" -> List.of("<https://example.org/old-licence>;rel=\"license\"");
      case "spaced" -> List.of("<https://example.org/old-licence>; rel = \"license\"");
      case "malformed" -> List.of(MALFORMED_LICENCE_LINK);
      case "alternate-then-license" -> List.of(ALTERNATE_THEN_LICENCE_LINK);
      case "license-then-alternate" -> List.of(LICENCE_THEN_ALTERNATE_LINK);
      case "quotedcomma" ->
          List.of(
              "<https://example.org/old-licence>; rel=\"license\"; title=\"a,b\"",
              "<https://example.org/meta>; rel=\"describedby\"; title=\"x,y\"");
      default -> List.of();
    };
  }

  // Required-B redirect shape cases: PRE-HANDLE redirect injection only. The "test-link-shape"
  // parameter is consumed by the test interceptor preHandle (see linkShapeInterceptor), which adds
  // the shape Link values before the production chain; the production redirect then carries the
  // resolved licence B through the real filter/wrapper. These cases do NOT exercise LinkShapeAdvice
  // (ResponseBodyAdvice), and no post-copy body-bearing required-B coverage is claimed here.
  private MvcResult performRedirectWithShape(String shape) throws Exception {
    return mockMvc
        .perform(
            get("/id/organisatie/42")
                .with(serverName("redirect.example.org"))
                .with(internal())
                .param("test-link-shape", shape))
        .andExpect(status().isFound())
        .andReturn();
  }

  private MvcResult performDefaultFacingNullLicenceWithShape(String shape) throws Exception {
    // INTERNAL override B installs the correcting wrapper; the default-facing dataset description
    // then requires the no-default tenant's null default licence. An anonymous request would
    // resolve null itself and deliberately pass through unwrapped, proving nothing about parsing.
    // The test-only ResponseBodyAdvice (LinkShapeAdvice, parameter "test-link-shape-advice")
    // injects after the production ResponseEntity Link headers are copied and before the converter
    // writes — the post-copy VOID advice path, used only by these required-null cases; a pre-handle
    // interceptor would be overwritten. Required-B redirect cases use performRedirectWithShape
    // (pre-handle injection) instead and never this advice.
    return mockMvc
        .perform(
            get("/.well-known/void")
                .with(serverName("nodefault.example.org"))
                .with(internal())
                .accept("text/turtle")
                .param("test-link-shape-advice", shape))
        .andExpect(status().isOk())
        .andReturn();
  }

  @Test
  void separateAlternateAndLicenceValuesKeepAlternateAndExactlyOneLicence() throws Exception {
    // Turn 9, shape "alternate-license": two header values, one alternate relation and one licence
    // relation. Proof: the alternate relation survives with its value and order, the stale licences
    // (early default + injected) are replaced, and exactly one licence relation — the resolved
    // override — remains, appended last.
    MvcResult result = performRedirectWithShape("alternate-license");
    assertThat(result.getResponse().getHeaders("Link"))
        .containsExactly(
            "<https://example.org/void.ttl>; rel=\"alternate\"; type=\"text/turtle\"",
            "<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void multiRelationValueWithoutLicenceSurvivesWholeAndExactlyOneLicenceRemains() throws Exception {
    // Turn 9, shape "multirel": one header value carrying two non-licence relations. Proof: both
    // relations survive with their values and order, and exactly one licence relation — the
    // resolved override — is appended last. Measured with the span-editing parser: the header is
    // canonicalized to one relation per value (an RFC 8288-equivalent form), so the two relations
    // arrive as two header values in their original order.
    MvcResult result = performRedirectWithShape("multirel");
    assertThat(result.getResponse().getHeaders("Link"))
        .containsExactly(
            "<https://example.org/a>; rel=\"alternate\"",
            "<https://example.org/b>; rel=\"describedby\"",
            "<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void quotedCommasInParamsSurviveAndExactlyOneLicenceRemains() throws Exception {
    // Turn 9, shape "quotedcomma": relation params whose quoted strings contain commas. Proof: the
    // describedby value with title="x,y" survives intact (the comma inside quotes does not split
    // it), the stale licences are replaced, and exactly one licence relation remains.
    MvcResult result = performRedirectWithShape("quotedcomma");
    assertThat(result.getResponse().getHeaders("Link"))
        .containsExactly(
            "<https://example.org/meta>; rel=\"describedby\"; title=\"x,y\"",
            "<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void noSpaceBeforeRelIsRecognizedAndNormalizedToExactlyOneLicence() throws Exception {
    // Turn 9, shape "nospace" (;rel="license" without a preceding space). Proof: recognised as a
    // licence relation, replaced, and exactly one licence relation — the resolved override —
    // remains; the early default is gone too.
    MvcResult result = performRedirectWithShape("nospace");
    assertThat(result.getResponse().getHeaders("Link"))
        .containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void combinedDescribedbyAndLicenceInOneValueKeepsDescribedbyAndExactlyOneLicence()
      throws Exception {
    // Turn 9, shape "combined": ONE valid header value carrying two relations (RFC 8288
    // #link-value): describedby + license. Proof, green with the route worker's span-editing
    // parser (turn 5): the value is split into its link-values (commas inside <> or quotes do not
    // split), the licence-only link-value is dropped, the describedby link-value survives whole,
    // and exactly one licence relation — the resolved override — remains. This test was the
    // red-first counterexample against the earlier per-value substring parser, which lost the
    // describedby relation.
    MvcResult result = performRedirectWithShape("combined");
    List<String> links = result.getResponse().getHeaders("Link");
    assertThat(links.stream().filter(v -> v.contains("rel=\"describedby\"")))
        .as("the describedby relation of a combined value survives")
        .isNotEmpty();
    assertThat(licenceLinks(result)).containsExactly("<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void unquotedLicenceRelationIsRecognizedAndNormalizedToExactlyOneLicence() throws Exception {
    // Turn 9, shape "unquoted" (rel=license as a bare token, valid per RFC 8288). Proof, green
    // with the span-editing parser (turn 5): the unquoted relation is recognized, the stale
    // licence link-value is dropped, and exactly one licence relation — the resolved override —
    // remains. This test was the red-first counterexample against the earlier substring parser,
    // which left two licence relations.
    MvcResult result = performRedirectWithShape("unquoted");
    List<String> links = result.getResponse().getHeaders("Link");
    assertThat(links.stream().filter(v -> v.contains("old-licence")))
        .as("the stale unquoted licence relation is replaced")
        .isEmpty();
    assertThat(links.stream().filter(v -> v.contains(LICENCE_INTERNAL)))
        .as("exactly one licence relation remains")
        .hasSize(1);
  }

  @Test
  void spacedRelEqualsQuotedLicenceIsRecognizedAndNormalizedToExactlyOneLicence() throws Exception {
    // Turn 9, shape "spaced" (rel = "license" with BWS around "=", valid per RFC 8288). Proof,
    // green with the span-editing parser (turn 5): whitespace around "=" is accepted, the stale
    // licence link-value is dropped, and exactly one licence relation — the resolved override —
    // remains. This test was the red-first counterexample against the earlier substring parser,
    // which left two licence relations.
    MvcResult result = performRedirectWithShape("spaced");
    List<String> links = result.getResponse().getHeaders("Link");
    assertThat(links.stream().filter(v -> v.contains("old-licence")))
        .as("the stale spaced licence relation is replaced")
        .isEmpty();
    assertThat(links.stream().filter(v -> v.contains(LICENCE_INTERNAL)))
        .as("exactly one licence relation remains")
        .hasSize(1);
  }

  @Test
  void malformedLicenceValueIsPreservedAndResolvedLicenceIsAddedSeparately() throws Exception {
    // Turn 10 proof, green with the route worker's all-or-nothing parser: garbage between the URI
    // reference and the first parameter makes the whole link-value malformed. This fixture has no
    // outer whitespace, so its trimmed malformed piece survives byte for byte and is not consumed
    // as a stale licence; rebuilding does not generally preserve outer whitespace. The resolved
    // override is a separate canonical link-value. The early default licence is still replaced.
    // Provenance (turn 11): required-B redirect case via performRedirectWithShape —
    // pre-handle injection (test-link-shape), NOT ResponseBodyAdvice; no post-copy body-bearing
    // required-B coverage is claimed.
    MvcResult result = performRedirectWithShape("malformed");
    assertThat(result.getResponse().getHeaders("Link"))
        .containsExactly(MALFORMED_LICENCE_LINK, "<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void malformedLicenceValueIsUntouchedWhenRequiredLicenceIsNull() throws Exception {
    // On default-facing no-default VOID, INTERNAL override B installs the wrapper but the required
    // licence is the tenant's null default. The malformed original is opaque to normalization:
    // this no-outer-whitespace fixture stays byte-for-byte untouched through the exact-match no-op,
    // and no replacement licence is invented. The production handler's own alternate links are
    // outside this focused assertion. Provenance (turn 11):
    // required-null VOID case via performDefaultFacingNullLicenceWithShape — post-copy
    // ResponseBodyAdvice (test-link-shape-advice), not pre-handle injection.
    MvcResult result = performDefaultFacingNullLicenceWithShape("malformed");
    List<String> links = result.getResponse().getHeaders("Link");
    assertThat(links.stream().filter(v -> v.contains("rel=\"license\"")))
        .containsExactly(MALFORMED_LICENCE_LINK);
  }

  @Test
  void alternateBeforeRepeatedLicenceSurvivesAndLicenceIsNormalized() throws Exception {
    // Turn 10 proof, green with the all-or-nothing parser: alternate first, licence second in one
    // link-value. Only the licence parameter is removed; alternate survives and exactly one
    // resolved override is appended as a separate canonical link-value. Provenance (turn 11):
    // required-B repeated-rel case via performRedirectWithShape — pre-handle injection
    // (test-link-shape), NOT ResponseBodyAdvice.
    MvcResult result = performRedirectWithShape("alternate-then-license");
    assertThat(result.getResponse().getHeaders("Link"))
        .containsExactly(ALTERNATE_LINK, "<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void licenceBeforeRepeatedAlternateSurvivesAndLicenceIsNormalized() throws Exception {
    // Turn 10 proof, green with the all-or-nothing parser: licence first, alternate second in one
    // link-value. Only the licence parameter is removed; alternate survives and exactly one
    // resolved override is appended as a separate canonical link-value. Provenance (turn 11):
    // required-B repeated-rel case via performRedirectWithShape — pre-handle injection
    // (test-link-shape), NOT ResponseBodyAdvice.
    MvcResult result = performRedirectWithShape("license-then-alternate");
    assertThat(result.getResponse().getHeaders("Link"))
        .containsExactly(ALTERNATE_LINK, "<" + LICENCE_INTERNAL + ">; rel=\"license\"");
  }

  @Test
  void alternateBeforeRepeatedLicenceSurvivesNullRequiredLicence() throws Exception {
    // Required null on default-facing no-default VOID removes only the licence parameter. The
    // alternate relation survives in its original link-value and no replacement licence is
    // invented; the production handler's own alternate links are outside this focused assertion.
    // Provenance (turn 11): required-null VOID case via performDefaultFacingNullLicenceWithShape —
    // post-copy ResponseBodyAdvice (test-link-shape-advice).
    MvcResult result = performDefaultFacingNullLicenceWithShape("alternate-then-license");
    List<String> links = result.getResponse().getHeaders("Link");
    assertThat(links.stream().filter(v -> v.contains("https://example.org/a")))
        .containsExactly(ALTERNATE_LINK);
    assertThat(links.stream().filter(v -> v.contains("rel=\"license\""))).isEmpty();
  }

  @Test
  void licenceBeforeRepeatedAlternateSurvivesNullRequiredLicence() throws Exception {
    // The reverse parameter order has the same required-null proof on default-facing no-default
    // VOID: only licence is removed, alternate survives, and no replacement licence is invented.
    // Provenance (turn 11): required-null VOID case via performDefaultFacingNullLicenceWithShape —
    // post-copy ResponseBodyAdvice (test-link-shape-advice).
    MvcResult result = performDefaultFacingNullLicenceWithShape("license-then-alternate");
    List<String> links = result.getResponse().getHeaders("Link");
    assertThat(links.stream().filter(v -> v.contains("https://example.org/a")))
        .containsExactly(ALTERNATE_LINK);
    assertThat(links.stream().filter(v -> v.contains("rel=\"license\""))).isEmpty();
  }
}
