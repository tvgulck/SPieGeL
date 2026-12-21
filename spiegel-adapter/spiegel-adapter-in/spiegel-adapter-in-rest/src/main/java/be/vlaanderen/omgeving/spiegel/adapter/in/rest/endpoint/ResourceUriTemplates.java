package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The URI template arithmetic of the endpoint kinds that resolve a resource URI from their path
 * variables (ADR 0031, decision 11): the {@code document} endpoint (feature 002) and the {@code
 * collection} endpoint (feature 022, FR-HTML-05) are both configured with a path template and a
 * resource template, fill the latter with the path variables and the tenant's base, and map a moved
 * resource's new URI back to a document URL of the same endpoint (FR-URI-08).
 */
final class ResourceUriTemplates {

  private ResourceUriTemplates() {}

  /** Fills the endpoint's resource URI template with the path variables and the tenant's base. */
  static String fillResourceUri(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      Map<String, String> pathVariables) {
    String resource = endpoint.resource();
    for (Map.Entry<String, String> variable : pathVariables.entrySet()) {
      resource = resource.replace("{" + variable.getKey() + "}", variable.getValue());
    }
    return resource.replace("{base}", tenant.base().toString());
  }

  /**
   * The document URL of a moved resource (FR-URI-08): the new resource URI matched against the
   * endpoint's resource template, then filled into the endpoint's path template; the new URI itself
   * when it does not match.
   */
  static String documentUrlOf(
      TenantConfiguration tenant, EndpointConfiguration endpoint, String newUri) {
    String base = tenant.base().toString();
    String template = endpoint.resource();
    if (template == null) {
      return newUri;
    }
    StringBuilder regex = new StringBuilder();
    Map<String, String> vars = new LinkedHashMap<>();
    java.util.regex.Matcher matcher =
        java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(template);
    int last = 0;
    while (matcher.find()) {
      String token = matcher.group(1);
      String literal = token.equals("base") ? base : null;
      regex.append(
          java.util.regex.Matcher.quoteReplacement(template.substring(last, matcher.start())));
      if (literal != null) {
        regex.append(literal);
      } else {
        regex.append("(?<").append(token).append(">[^/]+)");
      }
      last = matcher.end();
    }
    regex.append(java.util.regex.Matcher.quoteReplacement(template.substring(last)));
    java.util.regex.Matcher match =
        java.util.regex.Pattern.compile(regex.toString()).matcher(newUri);
    if (!match.matches()) {
      return newUri;
    }
    String path = endpoint.path();
    for (String var : variableNames(template)) {
      String value = match.group(var);
      if (value != null) {
        vars.put(var, value);
      }
    }
    for (Map.Entry<String, String> entry : vars.entrySet()) {
      path = path.replace("{" + entry.getKey() + "}", entry.getValue());
    }
    return tenant.base() + path;
  }

  /** The variable names of a URI template, in order. */
  private static List<String> variableNames(String template) {
    List<String> names = new ArrayList<>();
    java.util.regex.Matcher matcher =
        java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(template);
    while (matcher.find()) {
      if (!matcher.group(1).equals("base")) {
        names.add(matcher.group(1));
      }
    }
    return names;
  }
}
