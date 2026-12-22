package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
 * Feature 024 (FR-HTML-14): a value of one of the tenant's image properties ({@code
 * image-properties}) is a picture — the HTML page shows an {@code <img>} written on the server,
 * linked to the image's own URI, with the {@code src} from the tenant's rendition URL template
 * ({@code image-url-template}) or the image URI itself, and the alt text from the image's label or
 * description. The tenant's image hosts ({@code image-hosts}) are allowed in the page's
 * Content-Security-Policy {@code img-src} directive. A value of any other property still renders as
 * a link.
 */
@SpringBootTest(
    classes = ImageRenderingIntegrationTest.TestApp.class,
    properties = {
      "spring.mvc.throw-exception-if-no-handler-found=true",
      "spring.web.resources.add-mappings=false",
      "spring.mvc.problemdetails.enabled=true"
    })
@AutoConfigureMockMvc
class ImageRenderingIntegrationTest {

  private static final String BASE = "https://data.example.org";
  private static final String RENDITION_BASE = "https://renditions.example.org";
  private static final String DOCUMENT = "/doc/organisatie/42";
  private static final String IMAGE_1 = "https://images.example.org/photo42.jpg";
  private static final String IMAGE_2 = "https://images.example.org/photo43.jpg";
  private static final String IMAGE_3 = "https://images.example.org/photo44.jpg";
  private static final String TEMPLATE = "https://thumbs.example.org/thumb?src={uri}";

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
      // One tenant without a rendition template, one with; both declare the same image properties
      // and their own image host.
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
              Map.of(
                  "foaf", "http://xmlns.com/foaf/0.1/",
                  "schema", "https://schema.org/"),
              List.of("foaf:depiction", "schema:image"),
              null,
              List.of("images.example.org"));
      TenantConfiguration renditions =
          new TenantConfiguration(
              "renditions",
              URI.create(RENDITION_BASE),
              "renditions.example.org",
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
              Map.of(
                  "foaf", "http://xmlns.com/foaf/0.1/",
                  "schema", "https://schema.org/"),
              List.of("foaf:depiction", "schema:image"),
              TEMPLATE,
              List.of("thumbs.example.org"));
      return new WebAdapterConfiguration(List.of(example, renditions), List.of());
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
        // The root URI is rebuilt from the resource's parts, so both tenants' bases match.
        String rootUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
        SimpleRDF rdf = new SimpleRDF();
        Graph graph = rdf.createGraph();
        IRI root = rdf.createIRI(rootUri);
        IRI label = rdf.createIRI("http://www.w3.org/2000/01/rdf-schema#label");
        IRI description = rdf.createIRI("http://purl.org/dc/terms/description");
        IRI depiction = rdf.createIRI("http://xmlns.com/foaf/0.1/depiction");
        IRI image = rdf.createIRI("https://schema.org/image");
        IRI link = rdf.createIRI("http://example.org/link");
        IRI image1 = rdf.createIRI(IMAGE_1);
        IRI image2 = rdf.createIRI(IMAGE_2);
        IRI image3 = rdf.createIRI(IMAGE_3);
        IRI linked = rdf.createIRI(rootUri.replace("/42", "/7"));
        graph.add(root, label, rdf.createLiteral("Organisatie 42"));
        // An image with a label: the alt text is the label.
        graph.add(root, depiction, image1);
        graph.add(image1, label, rdf.createLiteral("Foto van Organisatie 42"));
        // An image with only a description: the alt text is the description.
        graph.add(root, image, image2);
        graph.add(image2, description, rdf.createLiteral("Een beschrijving van de foto"));
        // An image without label or description: the alt text is the image URI.
        graph.add(root, image, image3);
        // A non-image property: still a link, never an <img>.
        graph.add(root, link, linked);
        graph.add(linked, label, rdf.createLiteral("Organisatie 7"));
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

  @Test
  void imagePropertyRendersAnImgLinkedToTheImageUri() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // No rendition template configured: the src is the image URI itself, the alt its label, and
    // the image remains a resource with its own URI, linked.
    assertThat(body)
        .contains("<a href=\"" + IMAGE_1 + "\">")
        .contains("src=\"" + IMAGE_1 + "\"")
        .contains("alt=\"Foto van Organisatie 42\"");
  }

  @Test
  void altTextFallsBackToDescriptionAndThenToTheImageUri() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    assertThat(body)
        .contains("src=\"" + IMAGE_2 + "\"")
        .contains("alt=\"Een beschrijving van de foto\"")
        .contains("src=\"" + IMAGE_3 + "\"")
        .contains("alt=\"" + IMAGE_3 + "\"");
  }

  @Test
  void contentSecurityPolicyAllowsTheConfiguredImageHosts() throws Exception {
    mockMvc
        .perform(get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
        .andExpect(status().isOk())
        .andExpect(
            header()
                .string(
                    "Content-Security-Policy",
                    "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'"
                        + " images.example.org"));
  }

  @Test
  void nonImagePropertyStillRendersAsALink() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT).with(serverName("data.example.org")).header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andReturn();
    String body = result.getResponse().getContentAsString();
    String linked = BASE + "/id/organisatie/7";
    assertThat(body)
        .contains("<a href=\"" + linked + "\">Organisatie 7</a>")
        .doesNotContain("<img src=\"" + linked + "\"");
  }

  @Test
  void configuredRenditionTemplateIsAppliedToTheSrc() throws Exception {
    MvcResult result =
        mockMvc
            .perform(
                get(DOCUMENT)
                    .with(serverName("renditions.example.org"))
                    .header("Accept", "text/html"))
            .andExpect(status().isOk())
            .andExpect(
                header()
                    .string(
                        "Content-Security-Policy",
                        "default-src 'self'; script-src 'unsafe-inline'; img-src 'self'"
                            + " thumbs.example.org"))
            .andReturn();
    String body = result.getResponse().getContentAsString();
    // The {uri} placeholder is replaced by the URL-encoded image URI.
    assertThat(body)
        .contains(
            "src=\"https://thumbs.example.org/thumb?src=https%3A%2F%2Fimages.example.org%2Fphoto42.jpg\"")
        .contains("<a href=\"" + IMAGE_1 + "\">");
  }
}
