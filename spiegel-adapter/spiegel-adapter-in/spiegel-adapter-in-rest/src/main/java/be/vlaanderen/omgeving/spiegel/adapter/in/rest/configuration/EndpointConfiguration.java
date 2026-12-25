package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

/**
 * One endpoint of a tenant, as the web adapter needs it (ADR 0031). The bootstrap maps the YAML
 * properties to this type; the adapter does not depend on {@code spiegel-bootstrap}.
 *
 * @param kind the kind of endpoint; the web adapter registers a handler per kind
 * @param path the URI template of the endpoint, with typed variables such as {@code
 *     /doc/emissie/{id:[0-9]+}}; a {@code static} endpoint may end in a multi-segment variable,
 *     such as {@code /context/{*file}}
 * @param location the location template of a {@code redirect} endpoint; of a {@code static}
 *     endpoint, the directory its files are served from, e.g. {@code contexts/}, resolved against
 *     the classpath first and otherwise on the file system (see {@code StaticEndpointHandler})
 * @param status the redirect status of a {@code redirect} endpoint; {@code 303} by default
 * @param resource the resource URI template of a {@code document} or {@code collection} endpoint,
 *     with variables such as {@code {base}/id/{concept}/{id}}; the filled-in template is the URI of
 *     the described resource
 * @param profiles the names of the profiles a {@code document} endpoint offers (FR-CN-03, ADR
 *     0032); empty when the endpoint serves only the default profile
 * @param defaultProfile the profile served when the client asks for none or an unknown one (ADR
 *     0032, decision 4); {@code default} when the endpoint configures no profiles
 * @param dataSource the name of the data source this endpoint uses (ADR 0031, decision 10); {@code
 *     null} for the tenant's default data source
 * @param query the SPARQL query of a {@code collection} endpoint that lists the query's results
 *     instead of one subject's members (FR-EP-06, feature 042); {@code null} for a subject-bound
 *     collection and for every other kind
 * @param describes the fragment mode of a {@code document} endpoint (FR-URI-12, ADR 0089): {@code
 *     resource} (the default) describes one resource, whose URI template may end in a fixed
 *     fragment (phase 1); {@code document-and-fragments} describes the document together with every
 *     resource whose URI starts with the document URI plus {@code #} (phase 2, FR-URI-03)
 * @param filterSort the optional {@code filter-sort} group of a query collection endpoint
 *     (FR-EP-06, feature 087, ADR 0115): the filters and sort fields a client may use on the
 *     endpoint's paged list, bound into the configured query as variables; {@code null} for a
 *     subject-bound collection and for every other kind. Appended at the END of the record, per the
 *     insertion-position rule
 * @param resolver the resource-URI resolver (ADR 0121, feature 093); {@link Resolver#PATH_TEMPLATE}
 *     when absent
 * @param accept the allowlist of absolute URI prefixes for {@link Resolver#URI_PARAMETER}; empty
 *     otherwise
 * @param dataSourcesPerLevel the per-level data-source routing of a {@code document} or {@code
 *     collection} endpoint (ADR 0116, work item B, option 2): access-level name to data-source
 *     name, mapped from the YAML properties by the bootstrap; empty when absent
 *     <p>Insertion position (feature 093): {@code resolver} and {@code accept} are <strong>appended
 *     after {@code filterSort}</strong>, so every existing positional argument keeps its meaning.
 *     {@code dataSourcesPerLevel} is appended after {@code accept} (ADR 0116, work item B), for the
 *     same reason.
 */
public record EndpointConfiguration(
    Kind kind,
    String path,
    String location,
    int status,
    String resource,
    java.util.List<String> profiles,
    String defaultProfile,
    String dataSource,
    String query,
    String describes,
    FilterSortConfiguration filterSort,
    Resolver resolver,
    java.util.List<String> accept,
    java.util.Map<String, String> dataSourcesPerLevel) {

  public EndpointConfiguration {
    if (resolver == null) {
      resolver = Resolver.PATH_TEMPLATE;
    }
    if (accept == null) {
      accept = java.util.List.of();
    }
    if (dataSourcesPerLevel == null) {
      dataSourcesPerLevel = java.util.Map.of();
    }
  }

  /**
   * Constructor with the signature before {@code dataSourcesPerLevel} was appended (ADR 0116, work
   * item B): the per-level routing is empty, so the endpoint keeps the single-source routing of ADR
   * 0029. All existing positional call sites keep compiling unchanged.
   */
  public EndpointConfiguration(
      Kind kind,
      String path,
      String location,
      int status,
      String resource,
      java.util.List<String> profiles,
      String defaultProfile,
      String dataSource,
      String query,
      String describes,
      FilterSortConfiguration filterSort,
      Resolver resolver,
      java.util.List<String> accept) {
    this(
        kind,
        path,
        location,
        status,
        resource,
        profiles,
        defaultProfile,
        dataSource,
        query,
        describes,
        filterSort,
        resolver,
        accept,
        null);
  }

  /** The resource-URI resolvers (ADR 0121, feature 093); data-lookup follows in phase 2. */
  public enum Resolver {
    PATH_TEMPLATE,
    URI_PARAMETER,
    DATA_LOOKUP
  }

  /** The default {@code describes} mode: the document describes only the resource. */
  public static final String DESCRIBES_RESOURCE = "resource";

  /** The {@code describes} mode of a document with all its hash URIs (FR-URI-12, phase 2). */
  public static final String DESCRIBES_DOCUMENT_AND_FRAGMENTS = "document-and-fragments";

  /** Constructor without profiles: only the {@code default} profile (ADR 0032, decision 4). */
  public EndpointConfiguration(
      Kind kind, String path, String location, int status, String resource) {
    this(
        kind,
        path,
        location,
        status,
        resource,
        java.util.List.of(),
        "default",
        null,
        null,
        DESCRIBES_RESOURCE,
        null,
        null,
        null);
  }

  /** Constructor without a data source: the tenant's default data source. */
  public EndpointConfiguration(
      Kind kind,
      String path,
      String location,
      int status,
      String resource,
      java.util.List<String> profiles,
      String defaultProfile) {
    this(
        kind,
        path,
        location,
        status,
        resource,
        profiles,
        defaultProfile,
        null,
        null,
        DESCRIBES_RESOURCE,
        null,
        null,
        null);
  }

  /** The endpoint kinds the web adapter can register (ADR 0031, decision 2). */
  public enum Kind {
    REDIRECT,
    DOCUMENT,
    STATIC,
    SPARQL,
    PAGE,
    PORTAL,
    COLLECTION,
    EVENTS,
    SEARCH
  }
}
