package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service;

import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import java.util.List;
import java.util.Map;

/**
 * A {@link QueryCatalog} driven by configuration: queries per endpoint, per profile (ADR 0032,
 * decisions 3 and 4). The endpoint is identified by the resource's config id ({@code
 * tenantName:endpointPath}), the profile by its name. An endpoint without configured profiles, or a
 * profile without configured queries, falls back to the shipped queries of that profile: the
 * default queries of the profile {@code default}, and the list queries of the profile {@code list}
 * (ADR 0015), chosen from the variables of the resource. A tenant can override the list queries of
 * an endpoint with its own configured queries for the profile {@code list}.
 */
public class ConfigDrivenQueryCatalog implements QueryCatalog {

  private final Map<String, Map<String, List<String>>> queriesByEndpointKeyAndProfile;

  /**
   * @param queriesByEndpointKeyAndProfile the configured queries, as endpoint key ({@code
   *     tenantName:endpointPath}) to profile name to query templates
   */
  public ConfigDrivenQueryCatalog(
      Map<String, Map<String, List<String>>> queriesByEndpointKeyAndProfile) {
    this.queriesByEndpointKeyAndProfile = Map.copyOf(queriesByEndpointKeyAndProfile);
  }

  @Override
  public List<String> lookupQueries(SpResource resource, Profile profile) {
    Map<String, List<String>> profiles = queriesByEndpointKeyAndProfile.get(resource.configid());
    if (profiles != null) {
      List<String> configured = profiles.get(profile.name());
      if (configured != null) {
        return configured;
      }
    }
    Map<String, String> variables = resource.variables() != null ? resource.variables() : Map.of();
    if (ListQueries.LIST_PROFILE.equals(profile.name())) {
      return ListQueries.queriesFor(variables);
    }
    // FR-URI-12 (phase 2, ADR 0089): a document that describes its hash URIs too gets the fragment
    // query, which matches the fragments against the document URI bound as ?document. The query is
    // only chosen when that variable travels with the resource, so it can never run with an
    // unbound ?document (which would match every triple of the store).
    if ("document-and-fragments".equals(variables.get("describes"))
        && variables.get("document") != null) {
      return DefaultQueries.DEFAULT_QUERIES_WITH_FRAGMENTS;
    }
    return DefaultQueries.DEFAULT_QUERIES;
  }
}
