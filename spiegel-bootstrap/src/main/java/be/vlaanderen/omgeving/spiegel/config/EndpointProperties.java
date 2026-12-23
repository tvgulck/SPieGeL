package be.vlaanderen.omgeving.spiegel.config;

import java.util.Map;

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
 * @param describes whether a {@code document} or {@code collection} endpoint describes only the
 *     resource ({@code resource}, the default) or the document together with its hash URIs ({@code
 *     document-and-fragments})
 * @param dataSource name of the data source this endpoint uses; the tenant's default when omitted
 * @param defaultProfile the profile served when the client asks for none; required when an endpoint
 *     has several profiles (AC-5.11)
 * @param profiles the profiles of a {@code document} or {@code collection} endpoint, each with its
 *     own queries (ADR 0032). An endpoint without profiles uses the profile {@code default}
 */
public record EndpointProperties(
    Kind kind,
    String path,
    String location,
    Integer status,
    String resource,
    String describes,
    String dataSource,
    String defaultProfile,
    Map<String, ProfileProperties> profiles) {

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
