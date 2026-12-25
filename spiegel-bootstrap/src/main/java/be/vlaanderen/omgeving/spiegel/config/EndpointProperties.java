package be.vlaanderen.omgeving.spiegel.config;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * One configured endpoint of a tenant (ADR 0031). Every request is mapped to exactly one endpoint,
 * and the endpoint's configuration holds all that is needed to handle the request.
 *
 * @param kind the kind of endpoint; {@code redirect} and {@code document} are built by feature 001,
 *     {@code static} by feature 003, {@code collection} by feature 022 (AC-5.10)
 * @param path the URI template of the endpoint, with typed variables such as {@code
 *     /doc/emissie/{id:[0-9]+}}; required (AC-5.4)
 * @param location the location template of a {@code redirect} endpoint, with the same variables as
 *     its path; for a {@code static} endpoint, the directory the static files are served from, such
 *     as {@code classpath:/context/}
 * @param status the redirect status; {@code 303} by default, {@code 301} for a moved URI pattern
 * @param resource the resource URI template of a {@code document} or {@code collection} endpoint,
 *     filled in with the variables of the path; may contain {@code {base}} and end in a fixed
 *     fragment
 * @param dataSource name of the data source this endpoint uses; the tenant's default when omitted
 * @param defaultProfile the profile served when the client asks for none; required when an endpoint
 *     has several profiles (AC-5.11)
 * @param profiles the profiles of a {@code document} or {@code collection} endpoint, each with its
 *     own queries (ADR 0032). An endpoint without profiles uses the profile {@code default}
 * @param query the SPARQL CONSTRUCT query of a {@code collection} endpoint that lists the query's
 *     results as a paged collection instead of one subject's members (FR-EP-06, feature 042); the
 *     query is served as the endpoint's profile {@code list} and may use the paging variables of
 *     ADR 0015 ({@code ?collection}, {@code ?listLimit}, {@code ?listOffset}, {@code
 *     ?pageSizeLimit}, {@code ?hasMoreLimit}, {@code ?hasMoreOffset}). {@code null} for a
 *     subject-bound collection and for every other kind
 * @param describes the fragment mode of a {@code document} or {@code collection} endpoint
 *     (FR-URI-12, ADR 0089): {@code resource} (the default) describes one resource, whose URI
 *     template may end in a fixed fragment (phase 1); {@code document-and-fragments} describes the
 *     document together with every resource whose URI starts with the document URI plus {@code #}
 *     (phase 2, FR-URI-03)
 * @param filterSort the optional {@code filter-sort} group of a query collection endpoint
 *     (FR-EP-06, feature 087, ADR 0115): the filters and sort fields a client may use on the
 *     endpoint's paged list, bound into the configured query as variables; {@code null} for a
 *     subject-bound collection and for every other kind. Appended at the END of the record, per the
 *     insertion-position rule
 * @param resolver the resource-URI resolver of a document or collection endpoint (ADR 0121, feature
 *     093): {@code path-template} (the default when absent), {@code uri-parameter} or {@code
 *     data-lookup}; may be omitted
 * @param accept the allowlist of absolute URI prefixes for the {@code uri-parameter} resolver (ADR
 *     0121, decision 3); required when the resolver is {@code uri-parameter}, empty otherwise
 * @param dataSourcesPerLevel the per-level data-source routing of a {@code document} or {@code
 *     collection} endpoint (ADR 0116, work item B, option 2): access-level name to data-source
 *     name. The repository of a request is selected by the caller's access level: the source named
 *     for that level when present, otherwise {@code dataSource} or the tenant's default. Empty when
 *     absent, which keeps the single-source routing of ADR 0029
 *     <p>Insertion position (feature 093): {@code resolver} and {@code accept} are <strong>appended
 *     after {@code filterSort}</strong> (which feature 087 appended after {@code describes}), so
 *     every existing positional argument keeps its meaning. {@code dataSourcesPerLevel} is appended
 *     after {@code accept} (ADR 0116, work item B), for the same reason.
 */
public record EndpointProperties(
    Kind kind,
    String path,
    String location,
    Integer status,
    String resource,
    String dataSource,
    String defaultProfile,
    Map<String, ProfileProperties> profiles,
    String query,
    String describes,
    FilterSortProperties filterSort,
    String resolver,
    List<String> accept,
    Map<String, String> dataSourcesPerLevel) {

  // @ConstructorBinding pins the canonical constructor now that a convenience constructor keeps old
  // call sites compiling: Spring Boot deduces a bind constructor only when at most one candidate is
  // non-private, so without this annotation endpoint binding silently stops (same pattern as
  // DataSourceProperties).
  @ConstructorBinding
  public EndpointProperties {
    if (accept == null) {
      accept = List.of();
    }
    if (dataSourcesPerLevel == null) {
      dataSourcesPerLevel = Map.of();
    }
  }

  /**
   * Constructor with the signature before {@code dataSourcesPerLevel} was appended (ADR 0116, work
   * item B): the per-level routing is empty, so the endpoint routes every level to its own data
   * source or the tenant's default, exactly as before.
   */
  public EndpointProperties(
      Kind kind,
      String path,
      String location,
      Integer status,
      String resource,
      String dataSource,
      String defaultProfile,
      Map<String, ProfileProperties> profiles,
      String query,
      String describes,
      FilterSortProperties filterSort,
      String resolver,
      List<String> accept) {
    this(
        kind,
        path,
        location,
        status,
        resource,
        dataSource,
        defaultProfile,
        profiles,
        query,
        describes,
        filterSort,
        resolver,
        accept,
        null);
  }

  /** The kinds of endpoints (ADR 0031, decision 2). */
  public enum Kind {
    REDIRECT,
    DOCUMENT,
    SPARQL,
    PAGE,
    PORTAL,
    STATIC,
    COLLECTION,
    EVENTS,
    SEARCH
  }
}
