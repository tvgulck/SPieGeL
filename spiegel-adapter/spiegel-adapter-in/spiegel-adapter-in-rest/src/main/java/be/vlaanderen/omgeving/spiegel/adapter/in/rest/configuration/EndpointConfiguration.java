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
 * @param resource the resource URI template of a {@code document} endpoint, with variables such as
 *     {@code {base}/id/{concept}/{id}}; the filled-in template is the URI of the described resource
 * @param profiles the names of the profiles a {@code document} endpoint offers (FR-CN-03, ADR
 *     0032); empty when the endpoint serves only the default profile
 * @param defaultProfile the profile served when the client asks for none or an unknown one (ADR
 *     0032, decision 4); {@code default} when the endpoint configures no profiles
 * @param dataSource the name of the data source this endpoint uses (ADR 0031, decision 10); {@code
 *     null} for the tenant's default data source
 */
public record EndpointConfiguration(
    Kind kind,
    String path,
    String location,
    int status,
    String resource,
    java.util.List<String> profiles,
    String defaultProfile,
    String dataSource) {

  /** Constructor without profiles: only the {@code default} profile (ADR 0032, decision 4). */
  public EndpointConfiguration(
      Kind kind, String path, String location, int status, String resource) {
    this(kind, path, location, status, resource, java.util.List.of(), "default", null);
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
    this(kind, path, location, status, resource, profiles, defaultProfile, null);
  }

  /** The endpoint kinds the web adapter can register (ADR 0031, decision 2). */
  public enum Kind {
    REDIRECT,
    DOCUMENT,
    STATIC,
    SPARQL
  }
}
