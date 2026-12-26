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
 * endpoint configuration and, since AC-2.5 (spec 094, ADR 0122, decision 9, as amended by the
 * product owner), of its EXPLICIT cross-domain label extracts alone.
 *
 * <p>Refresh contract (product owner amendment): a refresh of an extract lands at a NEW application
 * start, delivered as a new configuration artefact (ADR 0013). The cross-domain content snapshot is
 * computed once per tenant per boot and shared by the handlers ({@link
 * CrossDomainExtractSnapshot}); same-JVM mutation of the classpath and shared or live-reloading
 * caches are out of scope. The description cache key is unchanged under this contract: the
 * in-memory cache is bound to one boot and never crosses a restart.
 */
public final class EntityTags {

  /** Used when the JAR manifest carries no {@code Implementation-Version}, e.g. in tests. */
  static final String FALLBACK_VERSION = "unknown";

  /** The number of hexadecimal characters of the SHA-256 hash that form the tag. */
  private static final int TAG_LENGTH = 16;

  private final String spiegelVersion;
  private final String configurationVersion;
  private final String bootId;

  public EntityTags(
      DeploymentInfo deployment,
      TenantConfiguration tenant,
      CrossDomainExtractSnapshot crossDomainExtracts) {
    this(deployment.bootId(), tenant, crossDomainExtracts);
  }

  public EntityTags(
      String bootId, TenantConfiguration tenant, CrossDomainExtractSnapshot crossDomainExtracts) {
    this.bootId = bootId;
    this.spiegelVersion = spiegelVersion();
    this.configurationVersion = configurationVersion(tenant, crossDomainExtracts);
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
   * status and resource template) and of its cross-domain extracts, so a rollout of the
   * configuration changes every tag even when the data did not.
   *
   * <p>AC-2.5 (spec 094, ADR 0122, decision 9, as amended): ONLY the explicit cross-domain
   * component joins the version, through the per-boot {@link CrossDomainExtractSnapshot} — each
   * extract in configured order (the order decides label priority, ADR 0122, decision 1) with its
   * classpath path and the SHA-256 of its raw bytes. A refresh rewrites the extract at the same
   * path, so hashing only the paths would miss it; the content hash moves exactly when the bytes
   * move. Vocabulary extracts never join the version, and a tenant without cross-domain extracts
   * keeps the exact canonical string of before, so its version, tags, cache keys and pages stay
   * byte-identical to the previous release (AC-3.1). A tenant that adds the cross-domain component
   * for the first time sees a one-time version change on that rollout.
   */
  static String configurationVersion(
      TenantConfiguration tenant, CrossDomainExtractSnapshot crossDomainExtracts) {
    StringBuilder canonical = new StringBuilder(tenant.id());
    for (EndpointConfiguration endpoint : tenant.endpoints()) {
      // The record's toString is deterministic: kind, path, location, status, resource.
      canonical.append('|').append(endpoint);
    }
    if (!crossDomainExtracts.isEmpty()) {
      canonical.append('|').append(crossDomainExtracts.material());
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
