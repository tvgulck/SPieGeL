package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Feature 027 (FR-HTML-11, ADR 0021): labels of external vocabularies come from the tenant's
 * configured extracts — reviewed vocabulary files on the classpath, parsed once at handler
 * construction and cached; vocabularies are never fetched from the web. The label of an IRI on an
 * HTML page is resolved in order: the label present in the description graph, then the configured
 * extracts (by the tenant's language priority), then a prefixed name when the tenant's prefix map
 * knows the namespace, else the full IRI.
 */
@SpringBootTest(
    classes = VocabularyLabelsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class VocabularyLabelsIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String DCT = "http://purl.org/dc/terms/";
  private static final String SKOS = "http://www.w3.org/2004/02/skos/core#";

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
                      "{base}/id/{concept}/{id}")),
              null,
              List.of(),
              List.of(),
              TenantConfiguration.DEFAULT_PAGE_SIZE,
              Map.of("dct", DCT, "skos", SKOS),
              List.of("nl", "en"),
              // Feature 094 AC-2.5 amendment: the cross-domain extract is configured through the
              // EXPLICIT cross-domain component, next to the vocabulary extracts — not through a
              // path convention. Both groups are consumed with the existing resolution order.
              new TenantConfiguration.LabelSources(
                  List.of("vocabularies/test-vocabulary.ttl"),
                  List.of("labels/algemeen-code-list.ttl")));
      return new WebAdapterConfiguration(List.of(example), List.of());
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
        if (!"42".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI root = rdf.createIRI(BASE + "/id/organisatie/42");
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        graph.add(root, label, rdf.createLiteral("Organisatie 42", "nl"));
        // A property whose IRI is in the extract, without a label in the graph: the extract's
        // label shows, chosen by the tenant's language priority (nl before en).
        graph.add(root, rdf.createIRI(DCT + "title"), rdf.createLiteral("Artikel 42"));
        // A property whose IRI is in the extract but with a label in the graph: the graph's label
        // wins over the extract.
        graph.add(root, rdf.createIRI(DCT + "creator"), rdf.createLiteral("Tom"));
        graph.add(rdf.createIRI(DCT + "creator"), label, rdf.createLiteral("Vervaardiger", "nl"));
        // A property whose prefix is known but with no label anywhere: the prefixed name shows.
        graph.add(root, rdf.createIRI(DCT + "description"), rdf.createLiteral("Een beschrijving"));
        // A property with an unknown IRI: the full IRI shows.
        graph.add(root, rdf.createIRI("http://example.org/p"), rdf.createLiteral("value"));
        // An object whose IRI is in the extract: the extract's label shows as the link text.
        graph.add(
            root, rdf.createIRI("http://example.org/related"), rdf.createIRI(SKOS + "prefLabel"));
        // Feature 094 phase 1 (ADR 0122): two objects of ANOTHER domain, labelled only in the
        // cross-domain extract (labels/algemeen-code-list.ttl, the tool's format). The first has
        // no label in the graph, so the extract's nl label shows; the second has a graph label,
        // which wins over the extract (FR-HTML-11 order, unchanged).
        graph.add(
            root,
            rdf.createIRI("http://example.org/relatedCodeList"),
            rdf.createIRI("https://data.algemeen.example.org/id/concept/123"));
        graph.add(
            root,
            rdf.createIRI("http://example.org/relatedCodeListNamed"),
            rdf.createIRI("https://data.algemeen.example.org/id/concept/456"));
        graph.add(
            rdf.createIRI("https://data.algemeen.example.org/id/concept/456"),
            label,
            rdf.createLiteral("Afvalstof (graph)", "nl"));
        return graph;
      };
    }
  }

  private static RequestPostProcessor serverName(String host) {
    return request -> {
      request.setServerName(host);
      return request;
    };
  }

  private String html() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    return result.getResponse().getContentAsString();
  }

  @Test
  void propertyInTheExtractShowsItsLabelByLanguagePriority() throws Exception {
    // dct:title has labels "titel"@nl and "title"@en in the extract; the tenant's priority is
    // nl, then en.
    // Feature 089 (ADR 0117, decision 4): the predicate row headers carry scope="row".
    assertThat(html()).contains("<th scope=\"row\">titel</th>");
  }

  @Test
  void labelInTheDescriptionGraphWinsOverTheExtract() throws Exception {
    // dct:creator has the label "maker"@nl in the extract, but the graph holds "Vervaardiger"@nl.
    assertThat(html())
        .contains("<th scope=\"row\">Vervaardiger</th>")
        .doesNotContain("<th scope=\"row\">maker</th>");
  }

  @Test
  void knownPrefixWithoutLabelShowsThePrefixedName() throws Exception {
    // dct:description is in no extract and has no label in the graph, but the prefix map knows
    // the dct namespace.
    assertThat(html())
        .contains("<th scope=\"row\">dct:description</th>")
        .doesNotContain("<th scope=\"row\">" + DCT + "description</th>");
  }

  @Test
  void unknownIriShowsTheFullIri() throws Exception {
    assertThat(html()).contains("<th scope=\"row\">http://example.org/p</th>");
  }

  @Test
  void objectInTheExtractShowsItsLabelAsLinkText() throws Exception {
    // The object skos:prefLabel has no label in the graph; the extract's nl label shows.
    assertThat(html()).contains("<a href=\"" + SKOS + "prefLabel\">voorkeurslabel</a>");
  }

  @Test
  void crossDomainObjectInTheExtractShowsItsLabelAsLinkText() throws Exception {
    // Feature 094 phase 1, AC-1.1: the linked concept of the other domain (algemeen) has no label
    // in the description graph; the cross-domain extract — configured through the EXPLICIT
    // label-sources.cross-domain-files component (not an ordinary label-sources.files entry), in
    // the extraction tool's format — supplies it, chosen by the tenant's language priority
    // (nl before en), and the link still points to the concept's IRI. A refreshed extract lands at
    // a fresh process JVM (restart-only contract): this in-JVM test reads the fixed classpath
    // extract once, so it proves consumption, not a same-JVM reload.
    assertThat(html())
        .contains(
            "<a href=\"https://data.algemeen.example.org/id/concept/123\">Milieuvergunning</a>")
        .doesNotContain(">Environment permit</a>");
  }

  @Test
  void crossDomainLabelInTheGraphWinsOverTheExtract() throws Exception {
    // AC-1.2: the graph holds "Afvalstof (graph)"@nl for the second concept; the extract's
    // "Afvalstof"@nl must not win (FR-HTML-11 order, unchanged by feature 094).
    assertThat(html())
        .contains(
            "<a href=\"https://data.algemeen.example.org/id/concept/456\">Afvalstof (graph)</a>")
        .doesNotContain(
            "<a href=\"https://data.algemeen.example.org/id/concept/456\">Afvalstof</a>");
  }

  @Test
  void crossDomainLabelsNeverEnterRdfResponses() throws Exception {
    // AC-1.4 (ADR 0021, decision 8): cross-domain labels are presentation only. The RDF response
    // carries the graph's own triples but none of the extract-only labels.
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/turtle"))
            .andExpect(status().isOk())
            .andReturn();
    String turtle = result.getResponse().getContentAsString();
    assertThat(turtle).contains("Organisatie 42");
    assertThat(turtle).doesNotContain("Milieuvergunning").doesNotContain("Environment permit");
  }
}
