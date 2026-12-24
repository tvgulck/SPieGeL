package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the parsing attribution of {@link ResourceUriTemplates} (feature 087 security
 * review, follow-up of A5): a filled resource URI or document URI that does not parse is refused as
 * a client error ({@link InvalidRequestException}, the existing {@code 400} {@code invalid-request}
 * problem) exactly when the trusted skeleton — the resource template with the path variables
 * replaced by a safe placeholder and {@code {base}} by the tenant's base, or the tenant's base
 * alone — does parse; when the skeleton itself does not parse, the configuration is misconfigured
 * and the original {@link IllegalArgumentException} propagates as a server error. No {@code
 * IllegalArgumentException} is blanket-mapped to a client error.
 */
class ResourceUriTemplatesTest {

  private static final String BASE = "https://data.example.org";

  private static TenantConfiguration tenant(EndpointConfiguration endpoint) {
    return new TenantConfiguration(
        "example", URI.create(BASE), "data.example.org", null, List.of(endpoint));
  }

  private static EndpointConfiguration documentEndpoint(String resource) {
    return new EndpointConfiguration(
        EndpointConfiguration.Kind.DOCUMENT, "/doc/{concept}/{id}", null, 0, resource);
  }

  @Test
  void aParseableResourceUriIsReturnedUnchanged() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("concept", "foo~bar", "id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    URI uri = ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri);

    assertThat(uri.toString()).isEqualTo(BASE + "/id/foo~bar/42");
  }

  @Test
  void aValueWithLegalButUnusualCharactersParsesUnchanged() {
    // Valid boundary inputs: sub-delimiters and non-ASCII characters are legal in a URI path and
    // must not be over-refused by the validation.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("concept", "fooé&bar", "id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    URI uri = ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri);

    assertThat(uri.toString()).isEqualTo(BASE + "/id/fooé&bar/42");
  }

  @Test
  void aClientPathValueThatBreaksTheResourceUriIsRefusedAsAnInvalidRequest() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("concept", "foo>bar", "id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("The request path contains a character that is not valid in a URI.");
  }

  @Test
  void aMisconfiguredResourceTemplateKeepsTheServerError() {
    // The template itself holds the illegal character, so the trusted skeleton does not parse
    // either: a configuration mistake, and the original IllegalArgumentException propagates.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id space/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("concept", "foo", "id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aResourceTemplateVariableWithoutAPathValueKeepsTheServerError() {
    // A template variable no path value fills keeps its braces, which are not valid in a URI, so
    // the skeleton does not parse either: a configuration mismatch, not a client error.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);
    Map<String, String> pathVariables = Map.of("id", "42");
    String resourceUri = ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void aParseableDocumentUriIsReturnedUnchanged() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    URI uri = ResourceUriTemplates.parseDocumentUri(tenant, BASE + "/doc/foo/42");

    assertThat(uri.toString()).isEqualTo(BASE + "/doc/foo/42");
  }

  @Test
  void aClientValueInTheRequestTargetIsRefusedAsAnInvalidRequest() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () -> ResourceUriTemplates.parseDocumentUri(tenant, BASE + "/doc/foo>bar/42"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("The request path contains a character that is not valid in a URI.");
  }
}
