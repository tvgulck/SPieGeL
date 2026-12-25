package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
import java.util.List;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Integration tests for the direct-handler URI-validation residual of the feature 087 security
 * review (follow-up of A5): a client-controlled path value that makes the filled resource URI — or,
 * on a query collection, the request URI — unparseable previously surfaced as an untranslated
 * {@link IllegalArgumentException} from {@link URI#create(String)} in the endpoint handler,
 * answered with a {@code 500}. Such a request value is a client error and now answers the existing
 * {@code 400} problem with type {@code invalid-request}. The attribution is exact: only when the
 * trusted configuration alone (the resource template with safe placeholders and the tenant's base)
 * parses is the failure attributed to the client's path values; a misconfigured template or base
 * keeps the {@code 500} {@code internal-error} mapping, and unrelated server failures keep theirs.
 *
 * <p><b>Reachability note (residual risk), scoped to what these tests measure.</b> These tests
 * exercise the direct handler through MockMvc, which has no servlet connector. For the exact
 * payloads below, MockMvc's request builder percent-encodes a raw {@code >} or space to {@code
 * %3E}/{@code %20}, and in this slice — which runs the default security chain — the default {@code
 * StrictHttpFirewall} refuses those two percent-encoded forms with {@code 400} before the handler;
 * the raw-URI post-processor restores the raw request target, which this chain lets through to the
 * handler. That is a measurement of these payloads on this chain only: no claim is made about every
 * percent-encoded form, about other payloads, or about what a shipped connector or a customized
 * firewall does — reachability on real deployments is not measured here. The tests pin the
 * handler-level mapping for requests that reach the handler (MockMvc slices, direct handler probes,
 * containers or front-ends that forward such values).
 */
@SpringBootTest(
    classes = ClientUriValidationIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class ClientUriValidationIntegrationTest {

  private static final String INVALID_REQUEST_TYPE =
      "https://w3id.org/spiegel/problem/invalid-request";
  private static final String INTERNAL_ERROR_TYPE =
      "https://w3id.org/spiegel/problem/internal-error";
  private static final String SOURCE_ERROR_TYPE = "https://w3id.org/spiegel/problem/source-error";

  private static final String BASE = "https://data.example.org";

  /** The generic detail of the {@code 400}: the client's raw value stays out of the response. */
  private static final String DETAIL =
      "The request path contains a character that is not valid in a URI.";

  /**
   * The configured query of the query collection; the stub use case stands in for running it. The
   * path template carries a variable so a client value reaches the request URI the handler parses.
   */
  private static final String QUERY =
      "CONSTRUCT { ?collection <http://www.w3.org/ns/hydra/core#member> ?member } WHERE { ?member"
          + " a <http://www.w3.org/2004/02/skos/core#Concept> }";

  @Autowired private MockMvc mockMvc;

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

    @Bean
    WebAdapterConfiguration webAdapterConfiguration() {
      TenantConfiguration example =
          new TenantConfiguration(
              "example",
              URI.create(BASE),
              "data.example.org",
              null,
              List.of(
                  // The shipped document endpoint shape (application.yml): the resource template
                  // embeds every path variable, so a client path value lands in the resource URI.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  // The shipped subject-bound collection shape, likewise.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.COLLECTION,
                      "/collection/{concept}/{id}",
                      null,
                      0,
                      "{base}/id/{concept}/{id}"),
                  // A query collection whose path template carries a variable, so a client value
                  // reaches the request URI that queryResource parses.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.COLLECTION,
                      "/query/{scope}/all",
                      null,
                      0,
                      null,
                      List.of(),
                      "default",
                      null,
                      QUERY,
                      EndpointConfiguration.DESCRIBES_RESOURCE,
                      null,
                      null,
                      null),
                  // A misconfigured resource template (trusted configuration mistake): the
                  // template itself holds a character that is not valid in a URI.
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/broken/{id}",
                      null,
                      0,
                      "{base}/id space/{id}"),
                  // A document endpoint whose resource template does NOT embed every path
                  // variable: a client value in the request target can break the document URI
                  // while the resource URI stays clean (ADR 0115 residual, closed in this
                  // increment by parsing the document URI in the handler too).
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/partial/{concept}/{id}",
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
      return new StubDescriptionCache();
    }

    /**
     * Stub that answers a minimal description graph, and raises the unrelated failures whose
     * mapping must be preserved: an unrelated server failure ({@code boom}) and a data-source
     * failure ({@code source}).
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        if ("boom".equals(spResource.localid())) {
          throw new IllegalStateException("boom");
        }
        if ("source".equals(spResource.localid())) {
          throw new SourceException(
              "The SPARQL endpoint could not be queried.", new RuntimeException("boom"));
        }
        return graphOf(spResource);
      };
    }

    private static Graph graphOf(be.vlaanderen.omgeving.spiegel.model.SpResource spResource) {
      String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
      SimpleRDF rdf = new SimpleRDF();
      Graph graph = rdf.createGraph();
      graph.add(
          rdf.createIRI(resourceUri),
          rdf.createIRI("http://example.org/p"),
          rdf.createLiteral("v"));
      return graph;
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
   * exercised directly. The default {@code StrictHttpFirewall} allows the raw character through; on
   * a real embedded Tomcat connector the request would be refused with {@code 400} before the
   * application — this post-processor claims no such reachability.
   */
  private static RequestPostProcessor rawUri(String uri) {
    return request -> {
      request.setRequestURI(uri);
      return request;
    };
  }

  @Test
  void aPathSegmentWithAnIllegalUriCharacterAnswers400InvalidRequest() throws Exception {
    // A raw > in a client path segment lands in the filled resource URI of the shipped template
    // shape and is refused where URI.create parsed it — a client error, 400 invalid-request, not
    // an untranslated IllegalArgumentException answered 500. Red-first: before the handler
    // validated the client-controlled values, this request answered 500 internal-error.
    mockMvc
        .perform(
            get("/doc/foo>bar/42")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle")
                .with(rawUri("/doc/foo>bar/42")))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.title").value("Bad Request"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.detail").value(DETAIL))
        .andExpect(jsonPath("$.instance").exists());
  }

  @Test
  void aPathSegmentWithASpaceAnswers400InvalidRequest() throws Exception {
    // Not specific to >: a raw space is just as illegal in the URI and — unlike > — is not even
    // refused by Jena's injection guard, so the handler-level validation is the line of defence
    // for template-embedded values. Red-first: this answered 500 before the fix.
    mockMvc
        .perform(
            get("/doc/foo bar/42")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle")
                .with(rawUri("/doc/foo bar/42")))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.title").value("Bad Request"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.detail").value(DETAIL))
        .andExpect(jsonPath("$.instance").exists());
  }

  @Test
  void aCollectionPathSegmentWithAnIllegalUriCharacterAnswers400InvalidRequest() throws Exception {
    // The subject-bound collection handler parses the same shipped template shape.
    // Red-first: this answered 500 before the fix.
    mockMvc
        .perform(
            get("/collection/foo>bar/42")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle")
                .with(rawUri("/collection/foo>bar/42")))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.title").value("Bad Request"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.detail").value(DETAIL))
        .andExpect(jsonPath("$.instance").exists());
  }

  @Test
  void aQueryCollectionRequestUriWithAnIllegalUriCharacterAnswers400InvalidRequest()
      throws Exception {
    // A query collection has no resource template; the handler parses the request URI itself
    // (base + getRequestURI), and the path template's variable carries the client value into it.
    // Red-first: this answered 500 before the fix.
    mockMvc
        .perform(
            get("/query/20>24/all")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle")
                .with(rawUri("/query/20>24/all")))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.title").value("Bad Request"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.detail").value(DETAIL))
        .andExpect(jsonPath("$.instance").exists());
  }

  @Test
  void aMisconfiguredResourceTemplateStillAnswers500() throws Exception {
    // Preservation: the template itself holds the illegal character, so the trusted skeleton does
    // not parse either — a configuration mistake, not a client error, and it keeps the 500
    // internal-error mapping. The validation must not blanket-map every IllegalArgumentException
    // to 400. Green before and after the fix.
    mockMvc
        .perform(
            get("/broken/42").with(serverName("data.example.org")).header("Accept", "text/turtle"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INTERNAL_ERROR_TYPE))
        .andExpect(jsonPath("$.title").value("Internal Server Error"))
        .andExpect(jsonPath("$.status").value(500))
        .andExpect(jsonPath("$.instance").exists());
  }

  @Test
  void anUnrelatedServerFailureStillAnswers500() throws Exception {
    // Preservation: a server failure that is not a URI parse failure keeps its mapping.
    mockMvc
        .perform(
            get("/doc/concept/boom")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INTERNAL_ERROR_TYPE))
        .andExpect(jsonPath("$.status").value(500));
  }

  @Test
  void aSourceFailureStillAnswers502() throws Exception {
    // Preservation: a failure of the data source keeps its own mapping.
    mockMvc
        .perform(
            get("/doc/concept/source")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isBadGateway())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(SOURCE_ERROR_TYPE))
        .andExpect(jsonPath("$.status").value(502));
  }

  @Test
  void aPathSegmentWithLegalSubDelimitersKeepsWorking() throws Exception {
    // Valid boundary inputs: characters that are legal in a URI path and pass the default
    // firewall raw must not be over-refused by the validation. Each request is answered 200 by
    // the stub use case.
    for (String segment :
        List.of(
            "foo~bar", "foo!bar", "foo&bar", "foo=bar", "foo+bar", "foo,bar", "foo:bar", "foo@bar",
            "foo$bar", "foo'bar", "foo(bar", "foo)bar", "foo*bar")) {
      mockMvc
          .perform(
              get("/doc/" + segment + "/42")
                  .with(serverName("data.example.org"))
                  .header("Accept", "text/turtle"))
          .andExpect(status().isOk());
    }
  }

  @Test
  void aValidCollectionRequestKeepsWorking() throws Exception {
    // Valid boundary input on the subject-bound collection endpoint.
    mockMvc
        .perform(
            get("/collection/foo~bar/42")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());
  }

  @Test
  void aValidQueryCollectionRequestKeepsWorking() throws Exception {
    // Valid boundary input on the query collection endpoint.
    mockMvc
        .perform(
            get("/query/2024/all")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk());
  }

  @Test
  void aDirtyDocumentUriWithACleanResourceUriIsRefusedBeforeDataAccess() throws Exception {
    // ADR 0115 residual, closed: on the /partial endpoint the resource template embeds only {id},
    // so the raw space in the request target leaves the resource URI clean
    // (https://data.example.org/id/42)
    // but breaks the document URI, which travels as the {@code document} variable into the binding
    // layer. Before the handler parsed the document URI too, this request reached the use case
    // (and on a real repository failed downstream as a 500); it is now refused as a client error
    // (400 invalid-request) at the handler, before any data access. Red-first: without the guard
    // this test answers 200 from the stub use case.
    mockMvc
        .perform(
            get("/partial/foo bar/42")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle")
                .with(rawUri("/partial/foo bar/42")))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.title").value("Bad Request"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.detail").value(DETAIL))
        .andExpect(jsonPath("$.instance").exists());
  }
}
