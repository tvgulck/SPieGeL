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

    URI uri = ResourceUriTemplates.parseDocumentUri(tenant, endpoint, "", BASE + "/doc/foo/42");

    assertThat(uri.toString()).isEqualTo(BASE + "/doc/foo/42");
  }

  @Test
  void aClientValueInTheRequestTargetIsRefusedAsAnInvalidRequest() {
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseDocumentUri(
                    tenant, endpoint, "", BASE + "/doc/foo>bar/42"))
        .isInstanceOf(InvalidRequestException.class)
        .hasMessage("The request path contains a character that is not valid in a URI.");
  }

  @Test
  void anIllegalCharacterInTheStaticPathPrefixKeepsTheServerError() {
    // ADR 0115 residual (skeleton asymmetry), closed: the illegal character sits in the endpoint's
    // static path prefix — trusted configuration — so the extended skeleton (base + context path +
    // path template with placeholders) does not parse either and the original
    // IllegalArgumentException propagates as a server error, where the old base-only skeleton
    // parsed and misattributed the failure to the client as a 400.
    EndpointConfiguration endpoint =
        new EndpointConfiguration(
            EndpointConfiguration.Kind.DOCUMENT, "/do>c/{id}", null, 0, "{base}/id/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () -> ResourceUriTemplates.parseDocumentUri(tenant, endpoint, "", BASE + "/do>c/42"))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void anIllegalCharacterInTheContextPathKeepsTheServerError() {
    // The other half of the same residual: the servlet context path is trusted configuration and
    // now travels in the skeleton, so an illegal character there is not blamed on the client.
    EndpointConfiguration endpoint = documentEndpoint("{base}/id/{concept}/{id}");
    TenantConfiguration tenant = tenant(endpoint);

    assertThatThrownBy(
            () ->
                ResourceUriTemplates.parseDocumentUri(
                    tenant, endpoint, "/ctx space", BASE + "/ctx space/doc/foo/42"))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(InvalidRequestException.class);
  }

  @Test
  void theSplitReconstructsTheUriExactly() {
    // ADR 0031, decision 11, lossless by construction: namespace + pad + "/" + localid is the URI
    // as parsed. The table pins the residuals closed in this increment: a port survives in the
    // namespace (previously dropped), and a "/" inside the query no longer truncates the localid
    // (previously taken from the raw string after its last "/").
    assertSplit(
        "https://data.example.org/id/emissie/5", "https://data.example.org", "/id/emissie", "5");
    assertSplit("https://data.example.org/ns/cbb", "https://data.example.org", "/ns", "cbb");
    assertSplit("https://data.example.org:8443/id/5", "https://data.example.org:8443", "/id", "5");
    assertSplit("https://data.example.org/a/b?x=/y", "https://data.example.org", "/a", "b?x=/y");
    assertSplit(
        "https://data.example.org/ns/cbb#Term", "https://data.example.org", "/ns", "cbb#Term");
    assertSplit("https://data.example.org/a/b?x=1#f", "https://data.example.org", "/a", "b?x=1#f");
    assertSplit("https://data.example.org/", "https://data.example.org", "", "");
  }

  @Test
  void aBareAuthorityCannotBeSplit() {
    // The reconstruction always inserts the "/" before the localid, so a URI without a path slash
    // is not representable; client-controlled values are refused upstream (NO_PATH, ADR 0121) and
    // a trusted template that produces one is a misconfiguration surfacing as a server error.
    assertThatThrownBy(() -> ResourceUriTemplates.split(URI.create("https://data.example.org")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ResourceUriTemplates.split(URI.create("https://data.example.org?x=1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aRelativeUriCannotBeSplit() {
    assertThatThrownBy(() -> ResourceUriTemplates.split(URI.create("/id/5")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static void assertSplit(String uri, String namespace, String pad, String localid) {
    ResourceUriTemplates.ResourceUriSplit split = ResourceUriTemplates.split(URI.create(uri));
    assertThat(split.namespace()).isEqualTo(namespace);
    assertThat(split.pad()).isEqualTo(pad);
    assertThat(split.localid()).isEqualTo(localid);
    assertThat(split.namespace() + split.pad() + "/" + split.localid()).isEqualTo(uri);
  }
}
