package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidResourceUriException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import java.util.Map;

/**
 * Resolves the resource URI of a document or collection request (ADR 0121, feature 093). The
 * endpoint's resolver chooses how: {@link EndpointConfiguration.Resolver#PATH_TEMPLATE} (the
 * default) fills the configured resource template with the path variables, exactly as before
 * feature 093; {@link EndpointConfiguration.Resolver#URI_PARAMETER} takes the resource URI from a
 * single {@code uri} query parameter, checked against the endpoint's {@code accept} allowlist
 * before any data access. Everything downstream — the namespace/pad/localid split, the {@code
 * SpResource}, the use case, negotiation, the cache key and the entity tag — is unchanged.
 *
 * <p>Deliberate readings, documented in ADR 0121's implementation note: one class with a switch
 * instead of an interface with three implementations, and the 400 kinds share the existing {@code
 * invalid-request} problem type with stable detail messages via {@link InvalidResourceUriException}
 * rather than each getting a problem type of their own. {@code data-lookup} follows in phase 2 and
 * is refused by the validator until then.
 */
final class ResourceUriResolver {

  private static final int MAX_URI_LENGTH = 2048;
  private static final String[] LIST_PARAMETERS = {"_property", "_inverse", "_page", "_search"};

  private ResourceUriResolver() {}

  static String resolve(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      Map<String, String> pathVariables,
      HttpServletRequest request) {
    if (endpoint.resolver() == EndpointConfiguration.Resolver.URI_PARAMETER) {
      return resolveUriParameter(tenant, endpoint, request);
    }
    return ResourceUriTemplates.fillResourceUri(tenant, endpoint, pathVariables);
  }

  /**
   * The resource URI from the {@code uri} parameter (ADR 0121, decisions 2-5). The servlet has
   * decoded the query parameter exactly once; the resulting string is the resource URI as sent,
   * still percent-encoded, and is returned verbatim (ADR 0031, decision 3).
   */
  private static String resolveUriParameter(
      TenantConfiguration tenant, EndpointConfiguration endpoint, HttpServletRequest request) {
    for (String name : LIST_PARAMETERS) {
      if (request.getParameter(name) != null) {
        throw new InvalidResourceUriException(
            InvalidResourceUriException.Kind.LIST_COMBINATION, name);
      }
    }
    String[] values = request.getParameterValues("uri");
    if (values == null || values.length == 0) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.MISSING, null);
    }
    if (values.length > 1) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.REPEATED, null);
    }
    String raw = values[0];
    if (raw.isBlank()) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.EMPTY, null);
    }
    if (raw.length() > MAX_URI_LENGTH) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.TOO_LONG, null);
    }
    // A raw '+' in the query string decodes to a space, which is invalid in a URI; a literal space
    // can never appear in a valid URI as sent either.
    if (raw.indexOf(' ') >= 0) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.INVALID_URI, null);
    }
    URI parsed;
    try {
      parsed = URI.create(raw);
    } catch (IllegalArgumentException e) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.INVALID_URI, null);
    }
    String scheme = parsed.getScheme();
    if (scheme == null || parsed.getHost() == null) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.NOT_ABSOLUTE, null);
    }
    // The namespace/pad/localid split of ADR 0031 (decision 11) reconstructs the URI as
    // namespace + pad + "/" + localid and therefore cannot represent a URI without a path
    // slash; such a client-controlled value must answer 400 here, not a 500 in the split.
    String rawPath = parsed.getRawPath();
    if (rawPath == null || rawPath.isEmpty()) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.NO_PATH, null);
    }
    boolean baseHttp =
        tenant.base().getScheme() != null && tenant.base().getScheme().equalsIgnoreCase("http");
    if (!scheme.equalsIgnoreCase("https") && !(baseHttp && scheme.equalsIgnoreCase("http"))) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.BAD_SCHEME, null);
    }
    if (parsed.getUserInfo() != null) {
      throw new InvalidResourceUriException(InvalidResourceUriException.Kind.USERINFO, null);
    }
    String normalised = normalise(raw, parsed);
    for (String prefix : endpoint.accept()) {
      if (normalised.startsWith(normalisePrefix(prefix))) {
        return raw;
      }
    }
    throw new InvalidResourceUriException(InvalidResourceUriException.Kind.OUTSIDE_ALLOWLIST, null);
  }

  /**
   * The comparison form of an encoded URI (ADR 0121, decision 3): scheme and host lowercased, a
   * default port removed, and the encoded tail after the authority exactly as sent — so {@code %2F}
   * never equals {@code /} and no decoding-based prefix bypass exists.
   */
  private static String normalise(String raw, URI parsed) {
    String scheme = parsed.getScheme().toLowerCase(Locale.ROOT);
    String host = parsed.getHost().toLowerCase(Locale.ROOT);
    StringBuilder result = new StringBuilder(scheme).append("://").append(host);
    int port = parsed.getPort();
    if (port != -1 && !isDefaultPort(scheme, port)) {
      result.append(':').append(port);
    }
    int authorityStart = raw.indexOf("://") + 3;
    int tailStart = authorityStart;
    while (tailStart < raw.length()
        && raw.charAt(tailStart) != '/'
        && raw.charAt(tailStart) != '?'
        && raw.charAt(tailStart) != '#') {
      tailStart++;
    }
    return result.append(raw.substring(tailStart)).toString();
  }

  private static String normalisePrefix(String prefix) {
    try {
      return normalise(prefix, URI.create(prefix));
    } catch (IllegalArgumentException e) {
      // The validator refuses malformed prefixes at start-up; keep the raw prefix as a safe
      // fallback.
      return prefix;
    }
  }

  private static boolean isDefaultPort(String scheme, int port) {
    return (scheme.equals("https") && port == 443) || (scheme.equals("http") && port == 80);
  }
}
