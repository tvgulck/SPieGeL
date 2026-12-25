package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import java.net.URI;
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
 *
 * <p>Since the follow-up of A5 of the feature 087 security review this class also parses the filled
 * resource URI and the request URI, attributing a parse failure to its cause: the filled URI mixes
 * the trusted configuration (the resource template and the tenant's base, a parsed {@link URI})
 * with the client-controlled path values and request target. When the filled URI does not parse
 * while the trusted skeleton — the same template with the path variables replaced by a safe
 * placeholder — does, the client's values are necessarily the cause (the fill is a pure string
 * substitution) and the request is refused as a client error with {@link InvalidRequestException}
 * (the existing {@code 400} {@code invalid-request} problem), where it previously surfaced as an
 * untranslated {@link IllegalArgumentException} answered with a {@code 500}. When the skeleton
 * itself does not parse, the template or the base is misconfigured — a server error — and the
 * original exception propagates, so no {@code IllegalArgumentException} is blanket-mapped to a
 * client error.
 */
final class ResourceUriTemplates {

  private ResourceUriTemplates() {}

  /**
   * The detail of the {@code 400} when a client-controlled value makes the URI unparseable:
   * generic, so the client's raw value stays out of the response.
   */
  private static final String INVALID_URI_DETAIL =
      "The request path contains a character that is not valid in a URI.";

  /**
   * The placeholder a path variable is replaced with in the trusted skeleton: a single unreserved
   * character, valid in every position of a URI template.
   */
  private static final String PLACEHOLDER = "x";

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
   * Parses the filled resource URI of a document or collection endpoint, attributing a parse
   * failure (feature 087 security review, follow-up of A5): when the URI does not parse and the
   * trusted skeleton — the resource template with every path variable replaced by a safe
   * placeholder and {@code {base}} by the tenant's base — does parse, the client-controlled path
   * values are necessarily the cause, and the request is refused with {@link
   * InvalidRequestException} (the existing {@code 400} {@code invalid-request} problem) instead of
   * an untranslated {@link IllegalArgumentException} (500). When the skeleton itself does not
   * parse, the resource template or the base is misconfigured and the original exception propagates
   * as a server error.
   */
  static URI parseResourceUri(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      Map<String, String> pathVariables,
      String resourceUri) {
    try {
      return URI.create(resourceUri);
    } catch (IllegalArgumentException exception) {
      if (parses(trustedSkeleton(tenant, endpoint, pathVariables))) {
        throw new InvalidRequestException(INVALID_URI_DETAIL);
      }
      throw exception;
    }
  }

  /**
   * Parses the document URI of a request — the tenant's base plus the raw request target — with the
   * analogous attribution to {@link #parseResourceUri}: the base is a parsed {@link URI} and
   * trusted, the request target is client-controlled, so a parse failure is refused as a client
   * error when the base alone, with a minimal path, parses; a base that does not parse is a
   * misconfiguration and keeps the server-error mapping.
   *
   * <p>Unlike {@link #parseResourceUri}, the trusted skeleton here contains only the tenant's base
   * and a minimal path; it omits the endpoint's static path prefix and any servlet context path. An
   * illegal character in that trusted static configuration can therefore be misattributed to the
   * client (400 instead of 500). This known asymmetry is recorded here; correcting it requires the
   * endpoint's static path context.
   */
  static URI parseDocumentUri(TenantConfiguration tenant, String documentUri) {
    try {
      return URI.create(documentUri);
    } catch (IllegalArgumentException exception) {
      String skeleton = tenant.base() == null ? null : tenant.base() + "/";
      if (parses(skeleton)) {
        throw new InvalidRequestException(INVALID_URI_DETAIL);
      }
      throw exception;
    }
  }

  /**
   * The trusted skeleton of an endpoint's resource URI: the resource template with every path
   * variable replaced by a safe placeholder and {@code {base}} by the tenant's base. A filled
   * resource URI that does not parse while this skeleton does owes its failure to the
   * client-controlled values the fill spliced in; a skeleton that does not parse itself indicts the
   * configuration. A template variable without a path value keeps its braces, which are not valid
   * in a URI, so that misconfiguration indicts the configuration too.
   */
  private static String trustedSkeleton(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      Map<String, String> pathVariables) {
    String template = endpoint.resource();
    if (template == null || tenant.base() == null) {
      return null;
    }
    String skeleton = template;
    for (String name : pathVariables.keySet()) {
      skeleton = skeleton.replace("{" + name + "}", PLACEHOLDER);
    }
    return skeleton.replace("{base}", tenant.base().toString());
  }

  /** Whether the string parses as a URI. */
  private static boolean parses(String uri) {
    if (uri == null) {
      return false;
    }
    try {
      URI.create(uri);
      return true;
    } catch (IllegalArgumentException exception) {
      return false;
    }
  }

  /**
   * The document URL of a moved resource (FR-URI-08): the new resource URI matched against the
   * endpoint's resource template, then filled into the endpoint's path template; the new URI itself
   * when it does not match.
   */
  static String documentUrlOf(
      TenantConfiguration tenant, EndpointConfiguration endpoint, String newUri) {
    String documentUrl = documentUrlIfMatches(tenant, endpoint, newUri);
    return documentUrl != null ? documentUrl : newUri;
  }

  /**
   * The document URL of a resource URI on one endpoint, or {@code null} when the URI does not match
   * the endpoint's resource template (or the endpoint configures none): the variant of {@link
   * #documentUrlOf} that reports the non-match instead of returning the URI itself, so a caller can
   * try the next endpoint (feature 085, ADR 0113). The mapping itself is identical to {@link
   * #documentUrlOf} — the same arithmetic a move's {@code Location} uses (FR-URI-08, ADR 0038).
   */
  static String documentUrlIfMatches(
      TenantConfiguration tenant, EndpointConfiguration endpoint, String uri) {
    String base = tenant.base().toString();
    String template = endpoint.resource();
    if (template == null) {
      return null;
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
    java.util.regex.Matcher match = java.util.regex.Pattern.compile(regex.toString()).matcher(uri);
    if (!match.matches()) {
      return null;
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
