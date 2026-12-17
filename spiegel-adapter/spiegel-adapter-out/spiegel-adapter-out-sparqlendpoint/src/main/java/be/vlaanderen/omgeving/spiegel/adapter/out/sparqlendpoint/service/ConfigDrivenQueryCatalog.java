package be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.service;

import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import java.util.List;
import java.util.Map;

/**
 * A {@link QueryCatalog} driven by configuration: queries per endpoint, per profile (ADR 0032,
 * decisions 3 and 4). The endpoint is identified by the resource's config id ({@code
 * tenantName:endpointPath}), the profile by its name. An endpoint without configured profiles, or a
 * profile without configured queries, falls back to the shipped default queries of the profile
 * {@code default}.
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
    if (profiles == null) {
      return DefaultQueries.DEFAULT_QUERIES;
    }
    return profiles.getOrDefault(profile.name(), DefaultQueries.DEFAULT_QUERIES);
  }
}
