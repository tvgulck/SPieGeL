package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;

/**
 * Negotiates the profile of a description per W3C Content Negotiation by Profile, as far as SPieGeL
 * needs it (FR-CN-03, request flow step 7): the {@code _profile} query parameter overrides the
 * {@code Accept-Profile} header; the header's entries — profile names or URIs, with optional
 * quality values — are weighed against the profiles the endpoint offers and the best match wins; a
 * URI matches by its last path or fragment segment. When nothing is asked for, or the request names
 * no offered profile, the endpoint's default profile applies (ADR 0032, decision 4). The response
 * names the chosen profile in a {@code Content-Profile} header and varies with {@code
 * Accept-Profile} when the header decided it.
 */
public class ProfileNegotiator {

  /** The outcome of negotiating the request's profile. */
  public record Selection(String profile, boolean byHeader) {}

  /** The query parameter that fixes the profile, like {@code _format} fixes the media type. */
  public static final String PROFILE_PARAMETER = "_profile";

  /** The header of W3C Content Negotiation by Profile. */
  public static final String ACCEPT_PROFILE_HEADER = "Accept-Profile";

  /** The response header that names the profile actually served. */
  public static final String CONTENT_PROFILE_HEADER = "Content-Profile";

  /**
   * Negotiates the profile of the request against the endpoint's offered profiles.
   *
   * @param request the incoming request
   * @param endpoint the endpoint the request matched
   * @return the chosen profile and whether the {@code Accept-Profile} header decided it
   */
  public Selection negotiate(HttpServletRequest request, EndpointConfiguration endpoint) {
    String parameter = request.getParameter(PROFILE_PARAMETER);
    if (parameter != null && !parameter.isBlank()) {
      String offered = offered(endpoint, parameter.trim());
      if (offered != null) {
        return new Selection(offered, false);
      }
      // An explicit _profile the endpoint does not offer: the default applies (step 7).
      return new Selection(endpoint.defaultProfile(), false);
    }
    String header = request.getHeader(ACCEPT_PROFILE_HEADER);
    if (header != null && !header.isBlank()) {
      Selection selected = bestOffered(endpoint, header);
      if (selected != null) {
        return selected;
      }
    }
    return new Selection(endpoint.defaultProfile(), false);
  }

  /** The offered profile matching the given name or URI, or {@code null}. */
  private static String offered(EndpointConfiguration endpoint, String nameOrUri) {
    String token = tokenOf(nameOrUri);
    if (endpoint.defaultProfile().equals(token)) {
      return endpoint.defaultProfile();
    }
    for (String profile : endpoint.profiles()) {
      if (profile.equals(token)) {
        return profile;
      }
    }
    return null;
  }

  /** The best-quality offered profile in the Accept-Profile header, or {@code null}. */
  private static Selection bestOffered(EndpointConfiguration endpoint, String header) {
    String best = null;
    double bestQuality = -1.0;
    for (String entry : header.split(",")) {
      String[] parts = entry.split(";");
      double quality = 1.0;
      for (int i = 1; i < parts.length; i++) {
        String part = parts[i].trim();
        if (part.startsWith("q=")) {
          try {
            quality = Double.parseDouble(part.substring(2));
          } catch (NumberFormatException ignored) {
            // A malformed quality leaves the default 1.0.
          }
        }
      }
      String offered = offered(endpoint, parts[0].trim());
      if (offered != null && quality > bestQuality) {
        best = offered;
        bestQuality = quality;
      }
    }
    return best == null ? null : new Selection(best, true);
  }

  /** The profile token of a name or URI: the last path or fragment segment. */
  private static String tokenOf(String nameOrUri) {
    String token = nameOrUri;
    int fragment = token.lastIndexOf('#');
    if (fragment >= 0) {
      token = token.substring(fragment + 1);
    }
    int slash = token.lastIndexOf('/');
    if (slash >= 0) {
      token = token.substring(slash + 1);
    }
    return token;
  }

  /** All profiles the endpoint offers: its configured profiles plus its default. */
  public static List<String> offeredProfiles(EndpointConfiguration endpoint) {
    List<String> all = new ArrayList<>(endpoint.profiles());
    if (!all.contains(endpoint.defaultProfile())) {
      all.add(endpoint.defaultProfile());
    }
    return List.copyOf(all);
  }
}
