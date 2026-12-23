package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Feature 085 (FR-URI-09, ADR 0113): the cross-endpoint successor document-URL mapping of {@link
 * SuccessorDocumentUrlMapper}, unit-tested without Spring. The tenant configures several document
 * endpoints next to the serving one — an alias with the same resource template but another path, a
 * unique pattern, the same resource template twice (configuration order decides), a resource
 * template on another host, an {@code ns} endpoint whose mapping is the identity — a {@code sparql}
 * endpoint without a resource template and a collection endpoint, neither of which is a candidate.
 *
 * <p>The mapping arithmetic itself is {@link ResourceUriTemplates}' — the same mapping a move's
 * {@code Location} uses (FR-URI-08, ADR 0038); these tests pin the candidate order and the raw-URI
 * fallback, not the arithmetic.
 */
class SuccessorDocumentUrlMapperTest {

  private static final String BASE = "https://data.example.org";

  /** The serving endpoint of most tests: the ordinary document endpoint. */
  private static final EndpointConfiguration SERVING =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT,
          "/doc/{concept}/{id}",
          null,
          0,
          "{base}/id/{concept}/{id}");

  /** Same resource template as the serving endpoint, another path, later in configuration order. */
  private static final EndpointConfiguration ALIAS =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT,
          "/doc/alias/{concept}/{id}",
          null,
          0,
          "{base}/id/{concept}/{id}");

  /** A pattern no other endpoint matches. */
  private static final EndpointConfiguration ZAAK =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT, "/doc/zaak/{id}", null, 0, "{base}/zaak/{id}");

  /** A resource template two endpoints share: the first in configuration order must win. */
  private static final EndpointConfiguration PERSOON =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT, "/doc/persoon/{id}", null, 0, "{base}/persoon/{id}");

  private static final EndpointConfiguration DUBBEL =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT, "/doc/dubbel/{id}", null, 0, "{base}/persoon/{id}");

  /** A resource template on another host than the tenant's base. */
  private static final EndpointConfiguration OTHER_HOST =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT,
          "/doc/x/{id}",
          null,
          0,
          "https://other.example.org/x/{id}");

  /** An {@code ns} endpoint whose resource template and path template have the same shape. */
  private static final EndpointConfiguration NS =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT, "/ns/{concept}", null, 0, "{base}/ns/{concept}");

  /** A kind without a resource template: never a candidate. */
  private static final EndpointConfiguration SPARQL =
      new EndpointConfiguration(EndpointConfiguration.Kind.SPARQL, "/sparql", null, 0, null);

  /** A collection endpoint with a matching template, but not a document-page candidate. */
  private static final EndpointConfiguration COLLECTION =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.COLLECTION, "/lists/{id}", null, 0, "{base}/collection/{id}");

  private static final TenantConfiguration TENANT =
      new TenantConfiguration(
          "example",
          URI.create(BASE),
          "data.example.org",
          null,
          List.of(SERVING, ALIAS, ZAAK, PERSOON, DUBBEL, OTHER_HOST, NS, COLLECTION, SPARQL));

  private static SuccessorDocumentUrlMapper mapperOf(EndpointConfiguration serving) {
    return SuccessorDocumentUrlMapper.of(TENANT, serving);
  }

  @Test
  void successorUnderTheServingEndpointMapsWithTheServingEndpointFirst() {
    // The successor matches the serving endpoint's template and the alias endpoint's too: the
    // serving endpoint wins, so the link is its document URL, not the alias endpoint's.
    assertThat(mapperOf(SERVING).documentUrlOf(BASE + "/id/organisatie/44"))
        .isEqualTo(BASE + "/doc/organisatie/44");
  }

  @Test
  void successorUnderAnotherEndpointsPatternMapsToThatEndpointsDocumentUrl() {
    // The serving endpoint's template does not match /zaak/3; the zaak endpoint's does.
    assertThat(mapperOf(SERVING).documentUrlOf(BASE + "/zaak/3")).isEqualTo(BASE + "/doc/zaak/3");
  }

  @Test
  void successorOnAnotherHostMapsToTheMatchingEndpointsDocumentUrl() {
    // The successor lives on another host: no {base} template matches it, but the endpoint whose
    // resource template is absolute on that host does — and its document URL is on the tenant's
    // base, like every document URL (ADR 0038's arithmetic).
    assertThat(mapperOf(SERVING).documentUrlOf("https://other.example.org/x/9"))
        .isEqualTo(BASE + "/doc/x/9");
  }

  @Test
  void successorMatchingNoEndpointKeepsItsRawUri() {
    // Another host no endpoint configures …
    assertThat(mapperOf(SERVING).documentUrlOf("https://elsewhere.example.org/y/1"))
        .isEqualTo("https://elsewhere.example.org/y/1");
    // … and a URI on the tenant's own host that matches no resource template either.
    assertThat(mapperOf(SERVING).documentUrlOf(BASE + "/nergens/1")).isEqualTo(BASE + "/nergens/1");
  }

  @Test
  void severalCandidateEndpointsChooseTheFirstInConfigurationOrder() {
    // /persoon/7 matches two endpoints with the same resource template: the first in
    // configuration order wins, deterministically.
    assertThat(mapperOf(SERVING).documentUrlOf(BASE + "/persoon/7"))
        .isEqualTo(BASE + "/doc/persoon/7");
  }

  @Test
  void identityMappingOfAnNsEndpointIsKept() {
    // The ns endpoint's resource template and path template have the same shape, so the mapping is
    // the identity for matching URIs: a term's successor that is another term of the same document
    // keeps working as the anchor in the same document (ADR 0096), and no other endpoint remaps it.
    assertThat(mapperOf(NS).documentUrlOf(BASE + "/ns/co#term1")).isEqualTo(BASE + "/ns/co#term1");
  }

  @Test
  void servingEndpointOutsideTheTenantsListIsStillTriedFirst() {
    // The mapper does not require the serving endpoint to be in the tenant's endpoint list: it is
    // always the first candidate.
    EndpointConfiguration standalone =
        new EndpointConfiguration(
            EndpointConfiguration.Kind.DOCUMENT, "/doc2/{id}", null, 0, "{base}/id2/{id}");
    assertThat(mapperOf(standalone).documentUrlOf(BASE + "/id2/5")).isEqualTo(BASE + "/doc2/5");
    // … and the tenant's own endpoints remain candidates after it.
    assertThat(mapperOf(standalone).documentUrlOf(BASE + "/zaak/3"))
        .isEqualTo(BASE + "/doc/zaak/3");
  }

  @Test
  void collectionEndpointsAreNotSuccessorDocumentCandidates() {
    // The collection template matches, but its list page is not the successor's document page:
    // ADR 0096 scoped this refinement to document endpoints, so the raw URI must remain.
    assertThat(mapperOf(SERVING).documentUrlOf(BASE + "/collection/9"))
        .isEqualTo(BASE + "/collection/9");
  }

  @Test
  void documentUrlOfKeepsItsRawUriFallbackContract() {
    // The refactor of ResourceUriTemplates (feature 085) must not change the ADR 0038 mapping a
    // move's Location uses: documentUrlOf still returns the URI itself on a non-match, where the
    // new documentUrlIfMatches reports the non-match as null so the next endpoint can be tried.
    assertThat(ResourceUriTemplates.documentUrlIfMatches(TENANT, SERVING, BASE + "/zaak/3"))
        .isNull();
    assertThat(ResourceUriTemplates.documentUrlOf(TENANT, SERVING, BASE + "/zaak/3"))
        .isEqualTo(BASE + "/zaak/3");
    assertThat(
            ResourceUriTemplates.documentUrlIfMatches(TENANT, SERVING, BASE + "/id/organisatie/44"))
        .isEqualTo(BASE + "/doc/organisatie/44");
    // An endpoint without a resource template never matches.
    assertThat(
            ResourceUriTemplates.documentUrlIfMatches(TENANT, SPARQL, BASE + "/id/organisatie/44"))
        .isNull();
  }
}
