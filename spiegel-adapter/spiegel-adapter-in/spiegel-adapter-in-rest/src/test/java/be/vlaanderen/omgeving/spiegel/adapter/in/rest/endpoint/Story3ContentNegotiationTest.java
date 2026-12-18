package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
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
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.tenant.TenantResolver;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.simple.SimpleRDF;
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

/**
 * Integration tests for content negotiation over RDF formats (feature 001, story 3, FR-3): every
 * description is offered in Turtle, N-Triples, RDF/XML, JSON-LD and RDF/JSON, chosen by format
 * suffix, then {@code _format}, then a manually parsed {@code Accept} header weighed against
 * SPieGeL's preference order. Feature 003 (FR-CN-11) adds plain {@code application/json} as a
 * variant of the JSON-LD format, so it is accepted where feature 001 answered {@code 406}. The stub
 * use case describes local id {@code 42} with a small graph and local id {@code 43} with a
 * predicate that cannot be written as RDF/XML.
 */
@SpringBootTest(
    classes = Story3ContentNegotiationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class Story3ContentNegotiationTest {

  private static final String NOT_ACCEPTABLE_TYPE =
      "https://w3id.org/spiegel/problem/not-acceptable";
  private static final String INVALID_REQUEST_TYPE =
      "https://w3id.org/spiegel/problem/invalid-request";

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";

  @Autowired private MockMvc mockMvc;

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @Import({
    TenantResolver.class,
    TenantFilter.class,
    EndpointRouteRegistrar.class,
    MetricsRecorder.class,
    ResourceNotFoundHandler.class,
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
                      "{base}/id/{concept}/{id}")));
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
     * Stub that describes local id {@code 42} with a small graph and local id {@code 43} with a
     * predicate that cannot be written as RDF/XML; anything else is unknown.
     */
    @Bean
    GetResourceUseCase getResourceUseCase() {
      return (userContext, spResource, profile) -> {
        String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        graph.add(
            rdf.createIRI(resourceUri),
            rdf.createIRI("http://example.org/p"),
            rdf.createLiteral("value"));
        if ("43".equals(spResource.localid())) {
          // A predicate whose local name is not a valid XML name: not writable as RDF/XML.
          graph.add(
              rdf.createIRI(resourceUri),
              rdf.createIRI("https://example.org/ns/eigenschap/123"),
              rdf.createLiteral("unwritable"));
        }
        if (!"42".equals(spResource.localid()) && !"43".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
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

  /** Parses a response body as the given RDF format. */
  private static Model parse(String body, Lang lang) {
    Model model = ModelFactory.createDefaultModel();
    RDFDataMgr.read(model, new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)), lang);
    return model;
  }

  @Test
  void offersAllFiveFormatsByAcceptHeaderAndEachParsesToTheSameGraph() throws Exception {
    // AC-3.1: each of the five media types gives a 200 with that Content-Type and a body that
    // parses as that format into the same graph.
    Map<String, Lang> formats = new LinkedHashMap<>();
    formats.put("text/turtle", Lang.TURTLE);
    formats.put("application/n-triples", Lang.NTRIPLES);
    formats.put("application/rdf+xml", Lang.RDFXML);
    formats.put("application/ld+json", Lang.JSONLD);
    formats.put("application/rdf+json", Lang.RDFJSON);
    Model reference = null;
    for (Map.Entry<String, Lang> entry : formats.entrySet()) {
      MvcResult result =
          mockMvc
              .perform(
                  get(DOCUMENT)
                      .with(serverName("data.example.org"))
                      .header("Accept", entry.getKey()))
              .andExpect(status().isOk())
              .andExpect(content().contentTypeCompatibleWith(entry.getKey()))
              .andReturn();
      Model parsed = parse(result.getResponse().getContentAsString(), entry.getValue());
      assertThat(parsed.size()).as("graph parsed from %s", entry.getKey()).isEqualTo(3);
      if (reference == null) {
        reference = parsed;
      } else {
        assertThat(parsed.isIsomorphicWith(reference))
            .as("%s parses to the same graph as text/turtle", entry.getKey())
            .isTrue();
      }
    }
  }

  @Test
  void formatSuffixChoosesTheFormatWhateverTheAcceptHeaderSays() throws Exception {
    // AC-3.2: each suffix gives its format, even with a conflicting Accept header.
    Map<String, String> suffixes = new LinkedHashMap<>();
    suffixes.put(".ttl", "text/turtle");
    suffixes.put(".nt", "application/n-triples");
    suffixes.put(".rdf", "application/rdf+xml");
    suffixes.put(".jsonld", "application/ld+json");
    suffixes.put(".rj", "application/rdf+json");
    for (Map.Entry<String, String> entry : suffixes.entrySet()) {
      mockMvc
          .perform(
              get(DOCUMENT + entry.getKey())
                  .with(serverName("data.example.org"))
                  .header("Accept", "application/rdf+xml"))
          .andExpect(status().isOk())
          .andExpect(content().contentTypeCompatibleWith(entry.getValue()));
    }
  }

  @Test
  void formatParameterBeatsTheAcceptHeader() throws Exception {
    // AC-3.3: ?_format=nt with Accept: text/turtle gives N-Triples.
    mockMvc
        .perform(
            get(DOCUMENT + "?_format=nt")
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/n-triples"));
  }

  @Test
  void defaultsToHtmlWithoutAcceptHeaderOrWithWildcardOnly() throws Exception {
    // AC-3.4, amended by feature 005 (ADR 0027): no Accept header, or only */*, gives HTML.
    mockMvc
        .perform(get(DOCUMENT).with(serverName("data.example.org")))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
    mockMvc
        .perform(get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "*/*"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
  }

  @Test
  void weighsQualityValuesOfTheAcceptHeader() throws Exception {
    // AC-3.5: application/ld+json;q=0.5, text/turtle;q=0.9 gives Turtle.
    mockMvc
        .perform(
            get(DOCUMENT)
                .with(serverName("data.example.org"))
                .header("Accept", "application/ld+json;q=0.5, text/turtle;q=0.9"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/turtle"));
  }

  @Test
  void breaksEqualQualityBySpiegelPreferenceOrder() throws Exception {
    // AC-3.6: application/rdf+xml, application/ld+json with equal quality gives JSON-LD, following
    // the preference order Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON.
    mockMvc
        .perform(
            get(DOCUMENT)
                .with(serverName("data.example.org"))
                .header("Accept", "application/rdf+xml, application/ld+json"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("application/ld+json"));
  }

  @Test
  void sendsVaryAndContentLocationWhenNegotiatedByAccept() throws Exception {
    // AC-3.7: a 200 negotiated by Accept has Vary: Accept and Content-Location set to the
    // format-specific URL.
    mockMvc
        .perform(
            get(DOCUMENT)
                .with(serverName("data.example.org"))
                .header("Accept", "application/ld+json"))
        .andExpect(status().isOk())
        .andExpect(header().string("Vary", "Accept"))
        .andExpect(header().string("Content-Location", BASE + DOCUMENT + ".jsonld"))
        .andExpect(header().string("Access-Control-Allow-Origin", "*"))
        .andExpect(
            header().string("Access-Control-Expose-Headers", "Link, Location, Content-Location"));
  }

  @Test
  void sendsNeitherVaryNorContentLocationOnAFormatSpecificUrl() throws Exception {
    // AC-3.8: a suffix or _format URL has no Vary: Accept and no Content-Location.
    mockMvc
        .perform(
            get(DOCUMENT + ".ttl").with(serverName("data.example.org")).header("Accept", "*/*"))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Vary"))
        .andExpect(header().doesNotExist("Content-Location"));
    mockMvc
        .perform(
            get(DOCUMENT + "?_format=nt")
                .with(serverName("data.example.org"))
                .header("Accept", "*/*"))
        .andExpect(status().isOk())
        .andExpect(header().doesNotExist("Vary"))
        .andExpect(header().doesNotExist("Content-Location"));
  }

  @Test
  void sendsLinkAlternatesForAllFiveFormats() throws Exception {
    // AC-3.9: every 200 has a Link header with rel="alternate" and the matching type for each of
    // the five formats, pointing to their suffix URLs.
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")))
            .andExpect(status().isOk())
            .andReturn();
    List<String> links = result.getResponse().getHeaders("Link");
    Map<String, String> expected = new LinkedHashMap<>();
    expected.put(".ttl", "text/turtle");
    expected.put(".nt", "application/n-triples");
    expected.put(".rdf", "application/rdf+xml");
    expected.put(".jsonld", "application/ld+json");
    expected.put(".rj", "application/rdf+json");
    assertThat(links).hasSize(6);
    for (Map.Entry<String, String> entry : expected.entrySet()) {
      assertThat(links)
          .as("Link alternate for %s", entry.getKey())
          .contains(
              "<"
                  + BASE
                  + DOCUMENT
                  + entry.getKey()
                  + ">; rel=\"alternate\"; type=\""
                  + entry.getValue()
                  + "\"");
    }
  }

  @Test
  void answersHeadLikeGetWithAnEmptyBody() throws Exception {
    // AC-3.10: HEAD has the same status and headers as GET, and an empty body.
    MvcResult result =
        mockMvc
            .perform(
                head(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andExpect(content().string(""))
            .andExpect(header().string("Vary", "Accept"))
            .andExpect(header().string("Content-Location", BASE + DOCUMENT + ".ttl"))
            .andExpect(header().string("Access-Control-Allow-Origin", "*"))
            .andReturn();
    assertThat(result.getResponse().getHeaders("Link")).hasSize(6);
  }

  @Test
  void servesHtmlForHtmlOnlyAcceptAndAcceptsPlainJson() throws Exception {
    // AC-3.11, amended by feature 005 (ADR 0027): Accept: text/html only gives the HTML page (200,
    // not 406); plain application/json is accepted (FR-CN-11, ADR 0017 decision 6) and is
    // served the same framed JSON-LD document as application/ld+json — this tenant configures no
    // context, so the two bodies are identical and neither carries a context Link header.
    mockMvc
        .perform(get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/html"));
    MvcResult json =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header("Accept", "application/json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/json"))
            .andReturn();
    MvcResult jsonLd =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header("Accept", "application/ld+json"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    assertThat(json.getResponse().getContentAsString())
        .isEqualTo(jsonLd.getResponse().getContentAsString());
    // Plain JSON is not an alternate suffix format: still exactly five alternates.
    assertThat(json.getResponse().getHeaders("Link")).hasSize(6);
  }

  @Test
  void rejectsUnknownFormatParameterWithNotAcceptable() throws Exception {
    // AC-3.12: _format=xyz gives 406 not-acceptable.
    mockMvc
        .perform(
            get(DOCUMENT + "?_format=xyz")
                .with(serverName("data.example.org"))
                .header("Accept", "*/*"))
        .andExpect(status().isNotAcceptable())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_ACCEPTABLE_TYPE));
  }

  @Test
  void rejectsSuffixAndFormatParameterThatDisagreeWithInvalidRequest() throws Exception {
    // AC-3.13: /doc/organisatie/42.ttl?_format=nt gives 400 invalid-request.
    mockMvc
        .perform(
            get(DOCUMENT + ".ttl?_format=nt")
                .with(serverName("data.example.org"))
                .header("Accept", "*/*"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE));
  }

  @Test
  void rejectsUnwritableRdfXmlWhenExplicitlyRequested() throws Exception {
    // AC-3.14: the description of 43 cannot be expressed in RDF/XML; asked for by suffix, by
    // _format or as the only acceptable format, the answer is 406 not-acceptable with a detail
    // saying so, and no RDF/XML body.
    String detail = "The description cannot be expressed in RDF/XML";
    mockMvc
        .perform(get("/doc/organisatie/43.rdf").with(serverName("data.example.org")))
        .andExpect(status().isNotAcceptable())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_ACCEPTABLE_TYPE))
        .andExpect(jsonPath("$.detail").value(detail));
    mockMvc
        .perform(
            get("/doc/organisatie/43?_format=rdf")
                .with(serverName("data.example.org"))
                .header("Accept", "*/*"))
        .andExpect(status().isNotAcceptable())
        .andExpect(jsonPath("$.type").value(NOT_ACCEPTABLE_TYPE))
        .andExpect(jsonPath("$.detail").value(detail));
    mockMvc
        .perform(
            get("/doc/organisatie/43")
                .with(serverName("data.example.org"))
                .header("Accept", "application/rdf+xml"))
        .andExpect(status().isNotAcceptable())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(NOT_ACCEPTABLE_TYPE))
        .andExpect(jsonPath("$.detail").value(detail));
  }

  @Test
  void fallsBackToTheNextAcceptableFormatWhenRdfXmlWasNegotiated() throws Exception {
    // AC-3.15: application/rdf+xml, text/turtle;q=0.5 on the description of 43 gives 200 in Turtle.
    mockMvc
        .perform(
            get("/doc/organisatie/43")
                .with(serverName("data.example.org"))
                .header("Accept", "application/rdf+xml, text/turtle;q=0.5"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith("text/turtle"))
        .andExpect(header().string("Content-Location", BASE + "/doc/organisatie/43.ttl"));
  }

  @Test
  void ignoresMediaTypeParametersInTheAcceptHeader() throws Exception {
    // AC-3.16: a JSON-LD profile parameter is accepted and ignored; the response Content-Type is
    // plain application/ld+json.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("data.example.org"))
                    .header(
                        "Accept",
                        "application/ld+json; profile=\"http://www.w3.org/ns/json-ld#compacted\""))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/ld+json"))
            .andReturn();
    assertThat(result.getResponse().getContentType()).doesNotContain("profile");
  }

  @Test
  void rejectsAnUnparseableAcceptHeaderWithInvalidRequest() throws Exception {
    // AC-3.17: Accept: text/turtle;q=abc gives 400 invalid-request.
    mockMvc
        .perform(
            get(DOCUMENT)
                .with(serverName("data.example.org"))
                .header("Accept", "text/turtle;q=abc"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.type").value(INVALID_REQUEST_TYPE));
  }
}
