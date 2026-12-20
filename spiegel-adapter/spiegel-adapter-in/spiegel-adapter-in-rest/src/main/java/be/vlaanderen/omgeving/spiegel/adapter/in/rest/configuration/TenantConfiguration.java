package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import java.net.URI;
import java.util.List;

/**
 * One tenant as the web adapter matches it against incoming requests (ADR 0031, decision 6).
 *
 * @param id the tenant's name in the configuration
 * @param base the tenant's public address; every URL SPieGeL sends is formed from it
 * @param matchHost the host name that matches this tenant; {@code null} when matched by path only
 * @param matchPathPrefix the internal path prefix the reverse proxy forwards for this tenant,
 *     dropped before endpoint matching; {@code null} when matched by host only
 * @param endpoints the tenant's endpoints
 * @param jsonLdContext the path of the tenant's JSON-LD context on its own host, e.g. {@code
 *     /context/v1.jsonld}, referred to by the {@code @context} of its framed JSON-LD descriptions
 *     and by the {@code Link} header of their plain JSON variant (ADR 0017); {@code null} when the
 *     tenant configures none
 * @param largeProperties the tenant's large properties as prefixed names, e.g. {@code co:element}
 *     (ADR 0015, decision 4): only these properties are answered as a paged list on a document URI
 *     with {@code ?_property=...}; a description links to such a list with {@code hydra:view}
 * @param pageSize the fixed number of members per page of the tenant's lists (ADR 0015, decision
 *     7); {@link #DEFAULT_PAGE_SIZE} when the tenant does not configure one
 * @param roleAccessLevels the tenant's role-to-access-level mapping (FR-AC-02): a caller's level is
 *     the highest level granted to any of their roles; empty when the tenant maps none
 * @param languages the tenant's language priority list for labels on HTML pages (FR-HTML-12), e.g.
 *     {@code [nl, en]}; the first is the default language. Empty when the tenant configures none,
 *     in which case the page language is {@code nl}
 * @param dataset the tenant's dataset metadata for the dataset description served at {@code
 *     /.well-known/void} (FR-META-01) and the licence header and footer (FR-META-02); {@code null}
 *     when the tenant configures none of it
 * @param examples the tenant's example SPARQL queries (FR-SPARQL-04), listed on the front page and
 *     the {@code /sparql} editor page and opened in the editor through their URL; empty when the
 *     tenant configures none
 */
public record TenantConfiguration(
    String id,
    URI base,
    String matchHost,
    String matchPathPrefix,
    List<EndpointConfiguration> endpoints,
    String jsonLdContext,
    List<String> largeProperties,
    int pageSize,
    java.util.Map<String, String> prefixes,
    DatasetMetadata dataset,
    String defaultDataSource,
    java.util.Map<String, String> roleAccessLevels,
    List<String> languages,
    List<ExampleQuery> examples) {

  /**
   * The dataset metadata of a tenant: the fixed facts of its dataset description at {@code
   * /.well-known/void} (FR-META-01) and of its licence references (FR-META-02). Every field may be
   * {@code null}; the dataset description omits what is absent.
   */
  public record DatasetMetadata(
      String title, String description, URI publisher, URI licence, URI sparqlEndpoint) {}

  /**
   * One example SPARQL query of a tenant (FR-SPARQL-04): an {@code .rq} file under version control,
   * loaded into {@code query}, with a plain-language {@code description} and shown under {@code
   * name} on the front page and the {@code /sparql} page.
   */
  public record ExampleQuery(String name, String description, String query) {}

  /** The page size of a tenant that configures no {@code pageSize} (ADR 0015, decision 7). */
  public static final int DEFAULT_PAGE_SIZE = 100;

  public TenantConfiguration {
    largeProperties = largeProperties == null ? List.of() : List.copyOf(largeProperties);
    examples = examples == null ? List.of() : List.copyOf(examples);
    if (pageSize <= 0) {
      throw new IllegalArgumentException("pageSize must be positive: " + pageSize);
    }
  }

  /** Constructor without a JSON-LD context, large properties or page size. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints) {
    this(id, base, matchHost, matchPathPrefix, endpoints, null);
  }

  /** Constructor without large properties or a page size: no lists, the default page size. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        List.of(),
        DEFAULT_PAGE_SIZE,
        java.util.Map.of(),
        null,
        null,
        null,
        null,
        null);
  }

  /** Constructor without a prefix map. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      int pageSize) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        pageSize,
        java.util.Map.of(),
        null,
        null,
        null,
        null,
        null);
  }

  /** Constructor without dataset metadata. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      int pageSize,
      java.util.Map<String, String> prefixes) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        pageSize,
        prefixes,
        null,
        null,
        null,
        null,
        null);
  }

  /** Constructor with large properties and the default page size. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        DEFAULT_PAGE_SIZE,
        java.util.Map.of(),
        null,
        null,
        null,
        null,
        null);
  }
}
