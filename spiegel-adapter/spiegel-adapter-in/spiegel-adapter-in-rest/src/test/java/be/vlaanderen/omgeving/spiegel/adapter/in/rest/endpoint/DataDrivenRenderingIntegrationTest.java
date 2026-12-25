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
import java.nio.charset.StandardCharsets;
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
 * Feature 031 (FR-HTML-06): what a page shows adapts to the data. The tenant's rendering rules
 * ({@code renderRules}) are evaluated in order when a literal value is rendered on the HTML pages,
 * then the shipped defaults — an {@code xsd:date} or {@code xsd:dateTime} literal as an ISO date
 * only ({@code yyyy-MM-dd}), an {@code xsd:boolean} literal as the yes/no of the page language
 * instead of {@code true}/{@code false} — since feature 078 (ADR 0106) the default language renders
 * the Dutch {@code ja}/{@code nee} on purpose. The first matching rule wins; when no rule matches,
 * the literal's lexical form is shown, as before. A tenant disables a shipped default by
 * redeclaring the same selector with renderer {@code default}.
 *
 * <p>The assertions target the {@code <span>} elements of the property table: the page also embeds
 * the description as JSON-LD (FR-HTML-04), which keeps the original lexical forms.
 */
@SpringBootTest(
    classes = DataDrivenRenderingIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class DataDrivenRenderingIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String PLAIN_BASE = "https://plain.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String XSD = "http://www.w3.org/2001/XMLSchema#";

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
      // One tenant that configures no rendering rules: the shipped defaults apply.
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
      // One tenant that disables the shipped boolean rule by redeclaring it with renderer
      // 'default', as a prefixed name expanded with its prefix map.
      TenantConfiguration plain =
          new TenantConfiguration(
              "plain",
              URI.create(PLAIN_BASE),
              "plain.example.org",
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
              Map.of("xsd", XSD),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              List.of(),
              null,
              List.of(),
              null,
              null,
              null,
              new TenantConfiguration.RenderRules(
                  List.of(
                      new TenantConfiguration.RenderRule(
                          "xsd:boolean", null, TenantConfiguration.RenderRule.RENDERER_DEFAULT))),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null);
      return new WebAdapterConfiguration(List.of(example, plain), List.of());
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
        // The root URI is rebuilt from the resource's parts, so the tenant's base matches.
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI resource = rdf.createIRI(rootUri);
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        graph.add(resource, label, rdf.createLiteral("Organisatie 42"));
        graph.add(
            resource,
            rdf.createIRI("https://example.org/ns/created"),
            rdf.createLiteral("2026-01-15T10:30:00", rdf.createIRI(XSD + "dateTime")));
        graph.add(
            resource,
            rdf.createIRI("https://example.org/ns/founded"),
            rdf.createLiteral("2020-05-01", rdf.createIRI(XSD + "date")));
        graph.add(
            resource,
            rdf.createIRI("https://example.org/ns/active"),
            rdf.createLiteral("true", rdf.createIRI(XSD + "boolean")));
        graph.add(
            resource,
            rdf.createIRI("https://example.org/ns/name"),
            rdf.createLiteral("plain value"));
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
   * The body of a response as text, decoded as UTF-8: the HTML answers are written as UTF-8 bytes
   * while the content type carries no charset parameter, so the mock response's default {@code
   * getContentAsString()} would decode them as ISO-8859-1 — the pattern feature 074 introduced and
   * feature 078 (ADR 0106) follows for its Dutch assertions.
   */
  private static String bodyOf(MvcResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  private String htmlOf(String host) throws Exception {
    MvcResult result =
        mockMvc
            .perform(get(DOCUMENT).with(serverName(host)).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    return bodyOf(result);
  }

  @Test
  void dateTimeAndDateLiteralsRenderAsDateOnly() throws Exception {
    String body = htmlOf("data.example.org");
    // The shipped date rule drops the time of an xsd:dateTime literal.
    assertThat(body).contains("<span>2026-01-15</span>");
    assertThat(body).doesNotContain("<span>2026-01-15T10:30:00</span>");
    // An xsd:date literal is already date-only.
    assertThat(body).contains("<span>2020-05-01</span>");
  }

  @Test
  void booleanLiteralRendersAsJaNee() throws Exception {
    String body = htmlOf("data.example.org");
    // The shipped boolean rule renders xsd:boolean as the interface texts of the page language:
    // feature 078 (ADR 0106) ships the nl bundle, so the default language renders ja/nee on
    // purpose instead of the base bundle's yes/no.
    assertThat(body).contains("<span>ja</span>");
    assertThat(body).doesNotContain("<span>true</span>").doesNotContain("<span>yes</span>");
  }

  @Test
  void plainStringLiteralIsUnchanged() throws Exception {
    String body = htmlOf("data.example.org");
    // No rule matches a plain string: its lexical form is shown, as before.
    assertThat(body).contains("<span>plain value</span>");
    assertThat(body).contains("Organisatie 42");
  }

  @Test
  void tenantDisablingTheBooleanRuleGetsTrueFalseAgain() throws Exception {
    String body = htmlOf("plain.example.org");
    // The tenant redeclared xsd:boolean with renderer 'default': the lexical form is shown, not
    // the yes/no word of the page language — ja since feature 078 (ADR 0106), yes before it.
    assertThat(body).contains("<span>true</span>");
    assertThat(body).doesNotContain("<span>ja</span>").doesNotContain("<span>yes</span>");
    // The other shipped default (dates) stays active.
    assertThat(body).contains("<span>2026-01-15</span>");
  }
}
