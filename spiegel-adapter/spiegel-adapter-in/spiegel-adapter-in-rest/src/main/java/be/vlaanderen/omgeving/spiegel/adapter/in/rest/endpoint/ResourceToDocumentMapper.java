package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maps a resource URI (an {@code id} URI) to its document URI ({@code doc} URI), using the tenant's
 * first {@code document} endpoint: its {@code resource} template, such as {@code
 * {base}/id/{concept}/{id}}, becomes a pattern, and its {@code path}, such as {@code
 * /doc/{concept}/{id}}, the replacement. Used to list entry points in the sitemap by their page URL
 * (FR-HTML-16).
 */
public final class ResourceToDocumentMapper {

  private ResourceToDocumentMapper() {}

  /**
   * Builds the mapper for a tenant, or {@code Optional#empty()} when the tenant has no {@code
   * document} endpoint with a resource template.
   */
  public static Optional<Function<String, String>> of(TenantConfiguration tenant) {
    return tenant.endpoints().stream()
        .filter(e -> e.kind() == EndpointConfiguration.Kind.DOCUMENT && e.resource() != null)
        .findFirst()
        .map(endpoint -> mapper(tenant, endpoint));
  }

  private static Function<String, String> mapper(
      TenantConfiguration tenant, EndpointConfiguration endpoint) {
    String base = tenant.base().toString();
    if (base.endsWith("/")) {
      base = base.substring(0, base.length() - 1);
    }
    String template = endpoint.resource().replace("{base}", base);
    StringBuilder regex = new StringBuilder();
    List<String> variables = new ArrayList<>();
    Matcher matcher = Pattern.compile("\\{[^}]+}").matcher(template);
    int last = 0;
    while (matcher.find()) {
      regex.append(Pattern.quote(template.substring(last, matcher.start())));
      String variable = matcher.group().substring(1, matcher.group().length() - 1);
      regex.append("(?<").append(variable).append(">[^/]+)");
      variables.add(variable);
      last = matcher.end();
    }
    regex.append(Pattern.quote(template.substring(last)));
    Pattern pattern = Pattern.compile(regex.toString());
    String path = endpoint.path();
    return resourceUri -> {
      Matcher match = pattern.matcher(resourceUri);
      if (!match.matches()) {
        return null;
      }
      String docPath = path;
      for (int i = 0; i < variables.size(); i++) {
        docPath = docPath.replace("{" + variables.get(i) + "}", match.group(i + 1));
      }
      return tenant.base() + docPath;
    };
  }
}
