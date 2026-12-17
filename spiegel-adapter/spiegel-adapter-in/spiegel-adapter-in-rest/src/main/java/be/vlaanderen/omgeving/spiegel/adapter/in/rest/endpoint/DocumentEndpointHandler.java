package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.RdfGraphToJenaMapper;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.model.AccessLevel;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.sparql.vocabulary.FOAF;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * One {@code document} endpoint: answers with the RDF description of the resource whose URI is the
 * endpoint's resource template filled in with the path variables (ADR 0031, decision 11). The
 * description is fetched through the {@link GetResourceUseCase} and enriched with the {@code
 * foaf:primaryTopic} and {@code foaf:page} links between the document and the resource (AC-2.5,
 * FR-URI-07). When the use case finds no resource, the {@code ResourceNotFoundException} propagates
 * and the advice turns it into a {@code 404} problem (AC-2.6).
 *
 * <p>The response's format is negotiated here, not by Spring (story 3, FR-3): a format suffix, then
 * the {@code _format} parameter, then the {@code Accept} header weighed against SPieGeL's
 * preference order. A response negotiated by {@code Accept} carries {@code Vary: Accept} and {@code
 * Content-Location} (AC-3.7); a format-specific URL carries neither (AC-3.8). Every {@code 200}
 * carries a {@code Link} header with an {@code alternate} for each of the five formats (AC-3.9).
 *
 * <p>Every {@code 200} description also carries a weak {@code ETag} and {@code Cache-Control:
 * public, max-age=0, must-revalidate} (ADR 0020, NFR-OPS-03): the tag covers the SPieGeL version,
 * the tenant's configuration version, the per-boot data version and the variant (media type and
 * profile), so a client that revalidates gets {@code 304 Not Modified} after a rollout. A matching
 * {@code If-None-Match} is answered with {@code 304} before anything is queried or serialised.
 *
 * <p>The description itself is served from the {@link DescriptionCache} (ADR 0020, decision 1): the
 * media type is not part of the cache key, so one cached graph serves every format of the profile.
 * The use case runs only on a cache miss.
 */
public class DocumentEndpointHandler {

  /** The profile every document endpoint serves in feature 001/002 (ADR 0032). */
  private static final Profile PROFILE = new Profile("default");

  /** The access level of the public, unauthenticated requests of feature 001/002. */
  private static final String ACCESS_LEVEL = AccessLevel.PUBLIC.name().toLowerCase(Locale.ROOT);

  /**
   * Revalidation is always required: the tag decides whether the cached representation is still
   * valid, so no fixed lifetime is promised (ADR 0020, NFR-OPS-03).
   */
  private static final String CACHE_CONTROL = "public, max-age=0, must-revalidate";

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final GetResourceUseCase useCase;
  private final DescriptionCache descriptionCache;
  private final EntityTags entityTags;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final RdfGraphToJenaMapper mapper = new RdfGraphToJenaMapper();

  public DocumentEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      GetResourceUseCase useCase,
      DescriptionCache descriptionCache,
      EntityTags entityTags) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.useCase = useCase;
    this.descriptionCache = descriptionCache;
    this.entityTags = entityTags;
  }

  /**
   * Handles a request that matched this endpoint's path template.
   *
   * @param pathVariables the variables of the endpoint's path template
   * @param request the incoming request, with the tenant's prefix and format suffix already
   *     stripped by the filter
   * @return the resource description in the negotiated format
   */
  public ResponseEntity<Model> describe(
      @PathVariable Map<String, String> pathVariables, HttpServletRequest request) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty()) {
      throw new NotAcceptableException(
          "None of the offered RDF formats (Turtle, JSON-LD, N-Triples, RDF/XML, RDF/JSON) is"
              + " acceptable to the client",
          true);
    }
    String resourceUri = fillTemplate(pathVariables);
    SpResource spResource = toSpResource(resourceUri, pathVariables);
    DescriptionCache.CacheKey cacheKey = cacheKey(spResource);

    // ADR 0020: the tag of the negotiated variant is computed from the key, the versions and the
    // variant alone, so a matching If-None-Match is answered without a query and serialisation.
    String etag = entityTags.weakTag(cacheKey, negotiation.candidates().get(0));
    String ifNoneMatch = request.getHeader(HttpHeaders.IF_NONE_MATCH);
    if (ifNoneMatch != null && EntityTags.matches(ifNoneMatch, etag)) {
      return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
          .header(HttpHeaders.ETAG, etag)
          .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
          .build();
    }

    Graph description = cachedDescription(cacheKey, spResource);
    Model model = mapper.toJenaModel(description);
    String documentUri = tenant.base() + request.getRequestURI();
    model.add(
        model.createResource(documentUri), FOAF.primaryTopic, model.createResource(resourceUri));
    model.add(model.createResource(resourceUri), FOAF.page, model.createResource(documentUri));

    RdfFormat format = chooseWritableFormat(negotiation, model);
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(format.mediaType())
            .header(HttpHeaders.ETAG, entityTags.weakTag(cacheKey, format))
            .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
            .header(HttpHeaders.LINK, alternateLinks(request).toArray(new String[0]))
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
            .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Link, Location, Content-Location");
    if (negotiation.byAccept()) {
      // AC-3.7: a response negotiated by Accept varies with it and points at the format-specific
      // URL; a format-specific URL carries neither (AC-3.8).
      response
          .header(HttpHeaders.VARY, HttpHeaders.ACCEPT)
          .header(HttpHeaders.CONTENT_LOCATION, suffixUrl(request, format));
    }
    // AC-3.10: HEAD answers with the same status and headers as GET, and an empty body.
    return response.body(HttpMethod.HEAD.matches(request.getMethod()) ? null : model);
  }

  /**
   * Returns the cached description, querying the use case only on a miss and storing its result in
   * the cache (ADR 0020, decision 1). The media type is not part of the key, so the first format
   * asked for fills the entry for every format of the profile.
   */
  private Graph cachedDescription(DescriptionCache.CacheKey cacheKey, SpResource spResource) {
    return descriptionCache
        .get(cacheKey)
        .orElseGet(
            () -> {
              Graph description =
                  useCase.getResourceDescription(
                      UserContext.of("anonymous", Set.of()), spResource, PROFILE);
              descriptionCache.put(cacheKey, description);
              return description;
            });
  }

  /**
   * The cache key of the description (ADR 0020, amended 2026-12-17): tenant, endpoint, the
   * resource's namespace/pad/localid, profile and access level. The endpoint key is the resource's
   * {@code configid}, {@code tenantId:path}.
   */
  private DescriptionCache.CacheKey cacheKey(SpResource spResource) {
    return new DescriptionCache.CacheKey(
        tenant.id(),
        spResource.configid(),
        spResource.namespace(),
        spResource.pad(),
        spResource.localid(),
        PROFILE.name(),
        ACCESS_LEVEL);
  }

  /**
   * Picks the first candidate that the description can be written in. RDF/XML is checked before
   * anything is sent, because Jena's RDF/XML writer fails on predicates that are not valid XML;
   * when RDF/XML was only negotiated among other acceptable formats, the next acceptable format is
   * chosen instead (AC-3.15).
   *
   * @throws NotAcceptableException when every candidate is an RDF/XML the description cannot be
   *     expressed in (AC-3.14)
   */
  private RdfFormat chooseWritableFormat(ContentNegotiator.Negotiation negotiation, Model model) {
    for (RdfFormat candidate : negotiation.candidates()) {
      if (candidate.lang() != Lang.RDFXML || canBeWrittenAsRdfXml(model)) {
        return candidate;
      }
    }
    throw new NotAcceptableException(
        "The description cannot be expressed in RDF/XML", negotiation.byAccept());
  }

  /**
   * Whether the model can be serialised as RDF/XML: Jena's writer is tried on a buffer, so no part
   * of a body is ever sent when it fails (FR-3, AC-3.14).
   */
  private static boolean canBeWrittenAsRdfXml(Model model) {
    try {
      RDFDataMgr.write(new ByteArrayOutputStream(), model, Lang.RDFXML);
      return true;
    } catch (RuntimeException exception) {
      return false;
    }
  }

  /** The {@code Link} header values with an {@code alternate} for each of the five formats. */
  private List<String> alternateLinks(HttpServletRequest request) {
    return Arrays.stream(RdfFormat.values())
        .map(
            format ->
                "<"
                    + suffixUrl(request, format)
                    + ">; rel=\"alternate\"; type=\""
                    + format.mediaType()
                    + "\"")
        .toList();
  }

  /**
   * The absolute format-specific URL of the requested document: the tenant's base, the request path
   * (tenant prefix and suffix already stripped) and the format's suffix.
   */
  private String suffixUrl(HttpServletRequest request, RdfFormat format) {
    return tenant.base() + request.getRequestURI() + format.suffix();
  }

  /** Fills the endpoint's resource URI template with the path variables and the tenant's base. */
  private String fillTemplate(Map<String, String> pathVariables) {
    String resource = endpoint.resource();
    for (Map.Entry<String, String> variable : pathVariables.entrySet()) {
      resource = resource.replace("{" + variable.getKey() + "}", variable.getValue());
    }
    return resource.replace("{base}", tenant.base().toString());
  }

  /**
   * Splits the resource URI into a {@link SpResource} (ADR 0031, decision 11): the namespace is the
   * scheme and host, the local id is what follows the last {@code /} of the path, query and
   * fragment included, and the pad is the path in between, without the last {@code /}.
   */
  private SpResource toSpResource(String resourceUri, Map<String, String> pathVariables) {
    URI uri = URI.create(resourceUri);
    String namespace = uri.getScheme() + "://" + uri.getHost();
    String path = uri.getRawPath();
    String pad = path.substring(0, path.lastIndexOf('/'));
    String localid = resourceUri.substring(resourceUri.lastIndexOf('/') + 1);
    return new SpResource(
        namespace, pad, localid, "document", pathVariables, tenant.id() + ":" + endpoint.path());
  }
}
