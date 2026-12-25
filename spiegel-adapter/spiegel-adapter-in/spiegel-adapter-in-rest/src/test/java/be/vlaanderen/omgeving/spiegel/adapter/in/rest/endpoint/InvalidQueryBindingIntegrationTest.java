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
import be.vlaanderen.omgeving.spiegel.model.exception.InvalidQueryBindingException;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import java.net.URI;
import java.util.List;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
import org.apache.jena.query.QueryParseException;
import org.apache.jena.sparql.ARQException;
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
 * Integration tests for follow-up A5 of the feature 087 security review: a client path segment
 * whose value cannot be bound into the query template — Jena's injection guard refuses the term,
 * for example a {@code >} that is bound as an IRI — is a client error and answers {@code 400} with
 * problem type {@code invalid-request}, where it previously surfaced as an untranslated {@code
 * ARQException} answered with a {@code 500}. Unrelated failures keep their own mapping: a raw
 * {@code ARQException} that is not the translated binding failure and a server-side template parse
 * failure stay a {@code 500} {@code internal-error}, and a data-source failure stays a {@code 502}
 * {@code source-error}.
 *
 * <p>The stub use case stands in for the application layer; that the real repository raises {@link
 * InvalidQueryBindingException} for a {@code >} path value (and only there) is pinned red-first by
 * {@code SparqlEndpointRepositoryTest}.
 *
 * <p><b>Reachability note (residual risk).</b> The endpoint's resource template below is
 * deliberately {@code {base}/id/{id}} and not the shipped {@code {base}/id/{concept}/{id}}. Since
 * the ADR 0115 residual follow-up the handler parses the document URI as well as the resource URI,
 * so a raw {@code >} in the request target is refused at the handler (400 invalid-request, the URI
 * detail) before the application layer is reached; on the real embedded Tomcat 11 connector it is
 * refused even earlier, and the default {@code StrictHttpFirewall} refuses {@code %3E}. The
 * binding-layer mapping tested here is therefore defence-in-depth for values that do reach the
 * application layer — decoded path values on stacks that forward percent-encoded forms, which the
 * handler cannot see — pinned in this slice through the stub's explicit {@code binding} trigger and
 * red-first at repository level by {@code SparqlEndpointRepositoryTest}; it is not a claim that
 * every shipped HTTP route returns this 400.
 */
@SpringBootTest(
    classes = InvalidQueryBindingIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class InvalidQueryBindingIntegrationTest {

  private static final String INVALID_REQUEST_TYPE =
      "https://w3id.org/spiegel/problem/invalid-request";
  private static final String INTERNAL_ERROR_TYPE =
      "https://w3id.org/spiegel/problem/internal-error";
  private static final String SOURCE_ERROR_TYPE = "https://w3id.org/spiegel/problem/source-error";

  private static final String BASE = "https://data.example.org";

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
                  new EndpointConfiguration(
                      EndpointConfiguration.Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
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
     * Stub that mirrors the failures the application layer propagates. The local id {@code binding}
     * raises the {@link InvalidQueryBindingException} the real repository raises for a value that
     * cannot be bound into the query template (pinned red-first by {@code
     * SparqlEndpointRepositoryTest}); the handler now refuses a raw {@code >} in the request target
     * itself before this stub is reached (ADR 0115 residual follow-up), so the trigger is an
     * explicit local id rather than a scan of the variables. The other local ids raise the
     * unrelated failures whose mapping must be preserved.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        String localid = spResource.localid();
        if ("binding".equals(localid)) {
          throw new InvalidQueryBindingException(
              "A value of the request could not be bound into the query.",
              new ARQException("Value for the parameter contains a SPARQL injection risk"));
        }
        if ("arq".equals(localid)) {
          // A raw ARQException that is not the translated binding failure.
          throw new ARQException("Value for the parameter contains a SPARQL injection risk");
        }
        if ("parse".equals(localid)) {
          // A malformed server-side query template: a parse failure, a server error.
          throw new QueryParseException("Malformed query template", 1, 1);
        }
        if ("source".equals(localid)) {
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

  @Test
  void aPathSegmentWithAnIriBreakoutCharacterAnswers400InvalidRequest() throws Exception {
    // A client path segment containing a raw > makes the request target — and with it the document
    // URI — unparseable, so the request is refused as a client error (400 invalid-request) and the
    // query is never run. Since the ADR 0115 residual follow-up the handler parses the document URI
    // too, so the refusal happens at the handler with the URI detail, earlier than the binding
    // layer this slice originally exercised (same status and problem type, earlier and more precise
    // attribution). MockMvc's request builder percent-encodes a raw > to %3E, which the default
    // StrictHttpFirewall rejects. The post-processor restores the raw URI to exercise the handler
    // and advice chain directly; this does not claim that embedded Tomcat forwards a raw > (its
    // connector refuses that request with 400 before the application).
    mockMvc
        .perform(
            get("/doc/foo>bar/42")
                .with(serverName("data.example.org"))
                .header("Accept", "*/*")
                .with(
                    request -> {
                      request.setRequestURI("/doc/foo>bar/42");
                      return request;
                    }))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.title").value("Bad Request"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(
            jsonPath("$.detail")
                .value("The request path contains a character that is not valid in a URI."))
        .andExpect(jsonPath("$.instance").exists());
  }

  @Test
  void anUnbindableValueReachingTheApplicationLayerAnswers400InvalidRequest() throws Exception {
    // Follow-up A5's mapping, pinned at web level: the InvalidQueryBindingException the repository
    // raises for a value that cannot be bound into the query template is a client error — 400
    // invalid-request with the binding detail — not a 500. The stub raises it for the local id
    // "binding"; that the real repository raises it (and only there) is pinned red-first by
    // SparqlEndpointRepositoryTest. Defence-in-depth: the handler now refuses the request-target
    // values it can see, so this mapping covers the values that still reach the application layer.
    mockMvc
        .perform(
            get("/doc/concept/binding")
                .with(serverName("data.example.org"))
                .header("Accept", "*/*"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE))
        .andExpect(jsonPath("$.title").value("Bad Request"))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(
            jsonPath("$.detail").value("A value of the request could not be bound into the query."))
        .andExpect(jsonPath("$.instance").exists());
  }

  @Test
  void aRawArqExceptionReachingTheWebLayerStillAnswers500() throws Exception {
    // Preservation: the advice maps only the translated binding failure to 400; a raw ARQException
    // is not blanket-mapped to a client error and keeps the internal-error mapping.
    mockMvc
        .perform(
            get("/doc/concept/arq").with(serverName("data.example.org")).header("Accept", "*/*"))
        .andExpect(status().isInternalServerError())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INTERNAL_ERROR_TYPE))
        .andExpect(jsonPath("$.status").value(500));
  }

  @Test
  void aServerTemplateParseFailureStillAnswers500() throws Exception {
    // Preservation: a malformed server-side query template is a server error, not a client error.
    mockMvc
        .perform(
            get("/doc/concept/parse").with(serverName("data.example.org")).header("Accept", "*/*"))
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
            get("/doc/concept/source").with(serverName("data.example.org")).header("Accept", "*/*"))
        .andExpect(status().isBadGateway())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(SOURCE_ERROR_TYPE))
        .andExpect(jsonPath("$.status").value(502));
  }
}
