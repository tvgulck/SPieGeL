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
import org.apache.commons.rdf.api.BlankNode;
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
 * Feature 037 (FR-RA-05): a class expression — {@code owl:unionOf} or {@code owl:intersectionOf}
 * whose object is an RDF list of named classes — renders on the HTML page as a readable,
 * comma-separated list of member links, each member shown by its label, instead of the raw {@code
 * rdf:first}/{@code rdf:rest} blank-node nesting. Every other blank node keeps today's nested
 * rendering, and the RDF answers are unchanged: this is HTML rendering only.
 */
@SpringBootTest(
    classes = ClassExpressionsIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class ClassExpressionsIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String DOCUMENT = "/doc/klasse/1";
  private static final String CLASS_A = BASE + "/id/klasse/A";
  private static final String CLASS_B = BASE + "/id/klasse/B";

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
                      "{base}/id/{concept}/{id}")));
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
        if (!"1".equals(spResource.localid()) && !"2".equals(spResource.localid())) {
          throw new ResourceNotFoundException(spResource);
        }
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        IRI rdfFirst = rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#first");
        IRI rdfRest = rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#rest");
        IRI rdfNil = rdf.createIRI("http://www.w3.org/1999/02/22-rdf-syntax-ns#nil");
        IRI classA = rdf.createIRI(CLASS_A);
        IRI classB = rdf.createIRI(CLASS_B);
        graph.add(classA, label, rdf.createLiteral("A"));
        graph.add(classB, label, rdf.createLiteral("B"));
        IRI root = rdf.createIRI(BASE + "/id/klasse/" + spResource.localid());
        graph.add(root, label, rdf.createLiteral("Klasse " + spResource.localid(), "nl"));
        // The class expression: owl:unionOf (class 1) or owl:intersectionOf (class 2) whose
        // object is the RDF list (rdf:first ex:A ; rdf:rest [ rdf:first ex:B ; rdf:rest rdf:nil ]).
        IRI expression =
            rdf.createIRI(
                "http://www.w3.org/2002/07/owl#"
                    + ("1".equals(spResource.localid()) ? "unionOf" : "intersectionOf"));
        BlankNode head = rdf.createBlankNode();
        BlankNode tail = rdf.createBlankNode();
        graph.add(root, expression, head);
        graph.add(head, rdfFirst, classA);
        graph.add(head, rdfRest, tail);
        graph.add(tail, rdfFirst, classB);
        graph.add(tail, rdfRest, rdfNil);
        // A normal blank node — an address — still renders nested, as today.
        BlankNode address = rdf.createBlankNode();
        graph.add(root, rdf.createIRI("http://example.org/address"), address);
        graph.add(
            address, rdf.createIRI("http://example.org/street"), rdf.createLiteral("Main Street"));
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

  /**
   * The visible page: from {@code <body>} on, so the machine-readable head (the embedded JSON-LD of
   * feature 017 carries the raw list triples) is not part of the assertions.
   */
  private static String visiblePartOf(String body) {
    return body.substring(body.indexOf("<body"));
  }

  @Test
  void unionOfRendersAsAReadableMemberList() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String visible = visiblePartOf(result.getResponse().getContentAsString());
    // The members are shown by their label, linked, comma-separated: 'A, B'.
    assertThat(visible)
        .contains("<a href=\"" + CLASS_A + "\">A</a>")
        .contains("<a href=\"" + CLASS_B + "\">B</a>")
        .contains("A</a><span>, </span>");
    // Not as raw rdf:first/rdf:rest blank-node nesting.
    assertThat(visible).doesNotContain("rdf-syntax-ns#first").doesNotContain("rdf-syntax-ns#rest");
  }

  @Test
  void intersectionOfRendersAsAReadableMemberList() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get("/doc/klasse/2")
                    .with(serverName("data.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String visible = visiblePartOf(result.getResponse().getContentAsString());
    assertThat(visible)
        .contains("<a href=\"" + CLASS_A + "\">A</a>")
        .contains("<a href=\"" + CLASS_B + "\">B</a>")
        .contains("A</a><span>, </span>")
        .doesNotContain("rdf-syntax-ns#first");
  }

  @Test
  void aNormalBlankNodeStillRendersNested() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String visible = visiblePartOf(result.getResponse().getContentAsString());
    // The address blank node keeps today's nested rendering: its own property rows.
    assertThat(visible).contains("http://example.org/street").contains("Main Street");
  }

  @Test
  void theRdfAnswersAreUnchanged() throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT).with(serverName("data.example.org")).accept("text/turtle"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/turtle"))
            .andReturn();
    String turtle = result.getResponse().getContentAsString();
    // The raw RDF list is still in the RDF answer (Turtle writes it in list shorthand); only the
    // HTML rendering changed.
    assertThat(turtle).contains("owl#unionOf").contains("( <" + CLASS_A + "> <" + CLASS_B + "> )");
  }
}
