package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DeploymentInfo;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.springframework.http.MediaType;

/**
 * Computes the weak entity tags of document responses (ADR 0020, decisions 4 and 5). A tag covers
 * everything a representation depends on: the SPieGeL version, the tenant's configuration version,
 * the per-boot data version, the described resource (the cache key: tenant, endpoint, resource,
 * profile and access level) and the variant (media type). It is sent as a short hash of those
 * parts, so the tag reveals no internal versions, and it is weak ({@code W/"…"}) because two nodes
 * may write the same graph with the triples or prefixes in another order: the representations are
 * equivalent, not byte for byte identical.
 *
 * <p>Because the tag is computed from the key, the versions and the negotiated variant alone, a
 * matching {@code If-None-Match} can be answered with {@code 304 Not Modified} without a query and
 * without serialisation.
 *
 * <p>One instance serves one tenant; the configuration version is the hash of that tenant's
 * endpoint configuration.
 */
public final class EntityTags {

  /** Used when the JAR manifest carries no {@code Implementation-Version}, e.g. in tests. */
  static final String FALLBACK_VERSION = "unknown";

  /** The number of hexadecimal characters of the SHA-256 hash that form the tag. */
  private static final int TAG_LENGTH = 16;

  private final String spiegelVersion;
  private final String configurationVersion;
  private final String bootId;

  public EntityTags(DeploymentInfo deployment, TenantConfiguration tenant) {
    this(deployment.bootId(), tenant);
  }

  public EntityTags(String bootId, TenantConfiguration tenant) {
    this.bootId = bootId;
    this.spiegelVersion = spiegelVersion();
    this.configurationVersion = configurationVersion(tenant);
  }

  /**
   * The weak entity tag of one variant of a description: {@code W/"<16 hex chars>"}.
   *
   * @param key the cache key of the described resource: tenant, endpoint, resource, profile and
   *     access level
   * @param mediaType the media type of the response variant, e.g. {@code text/turtle}, {@code
   *     application/ld+json} or plain {@code application/json}
   * @return the weak tag, e.g. {@code W/"0123456789abcdef"}
   */
  public String weakTag(DescriptionCache.CacheKey key, MediaType mediaType) {
    return "W/\""
        + shortHash(
            spiegelVersion,
            configurationVersion,
            bootId,
            key.tenantId(),
            key.endpointKey(),
            key.namespace(),
            key.pad(),
            key.localid(),
            key.profile(),
            key.accessLevel(),
            mediaType.toString())
        + "\"";
  }

  /**
   * Whether an {@code If-None-Match} header matches the tag. The comparison is weak (RFC 9110): the
   * {@code W/} prefixes are ignored, and {@code *} matches any tag.
   *
   * @param ifNoneMatch the request's {@code If-None-Match} header value
   * @param weakTag the tag of the negotiated variant, as sent in the {@code ETag} header
   * @return {@code true} when the header matches, so the response is {@code 304 Not Modified}
   */
  public static boolean matches(String ifNoneMatch, String weakTag) {
    for (String candidate : ifNoneMatch.split(",")) {
      String trimmed = candidate.trim();
      if (trimmed.equals("*") || stripWeakPrefix(trimmed).equals(stripWeakPrefix(weakTag))) {
        return true;
      }
    }
    return false;
  }

  /**
   * The SPieGeL version, read from the {@code Implementation-Version} of the running JAR's
   * manifest, with a constant fallback when it is absent (ADR 0020, consequence: the SPieGeL
   * version must be known at run time).
   */
  static String spiegelVersion() {
    String version = EntityTags.class.getPackage().getImplementationVersion();
    return version == null || version.isBlank() ? FALLBACK_VERSION : version;
  }

  /**
   * The version of the tenant's configuration: a short hash of its endpoints (kind, path, location,
   * status and resource template), so a rollout of the configuration changes every tag even when
   * the data did not.
   */
  static String configurationVersion(TenantConfiguration tenant) {
    StringBuilder canonical = new StringBuilder(tenant.id());
    for (EndpointConfiguration endpoint : tenant.endpoints()) {
      // The record's toString is deterministic: kind, path, location, status, resource.
      canonical.append('|').append(endpoint);
    }
    return shortHash(canonical.toString());
  }

  /** The first {@value #TAG_LENGTH} hexadecimal characters of the SHA-256 hash of the parts. */
  private static String shortHash(String... parts) {
    MessageDigest digest = sha256();
    for (String part : parts) {
      digest.update(part.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) 0); // separates the parts, so they cannot blur into each other
    }
    StringBuilder hex = new StringBuilder(TAG_LENGTH);
    for (byte b : digest.digest()) {
      if (hex.length() >= TAG_LENGTH) {
        break;
      }
      hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
    }
    return hex.toString();
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is not available", exception);
    }
  }

  private static String stripWeakPrefix(String tag) {
    return tag.startsWith("W/") ? tag.substring(2) : tag;
  }
}
