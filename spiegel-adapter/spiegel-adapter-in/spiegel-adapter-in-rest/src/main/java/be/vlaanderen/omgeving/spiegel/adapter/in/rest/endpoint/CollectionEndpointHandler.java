package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.FilterSortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.SortConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.FramedJsonLdWriter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.RdfGraphToJenaMapper;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.Skolemizer;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.HtmlErrorPages;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidListParameterException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidListParameterException.Reason;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidRequestException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.AuthenticationFilter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.LicenceResolver;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.request.RequestIdFilter;
import be.vlaanderen.omgeving.spiegel.application.port.in.GetResourceUseCase;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import be.vlaanderen.omgeving.spiegel.application.service.GetResourceService;
import be.vlaanderen.omgeving.spiegel.model.AccessLevel;
import be.vlaanderen.omgeving.spiegel.model.ListPageGraph;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.MovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.RemovedException;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.apache.commons.rdf.api.Graph;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.sparql.vocabulary.FOAF;
import org.apache.jena.vocabulary.SKOS;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code collection} endpoint (FR-HTML-05, feature 022): answers with a SKOS collection and its
 * members. The endpoint is configured like a {@code document} endpoint — a path template such as
 * {@code /collection/{concept}/{id}} and a resource template such as {@code
 * {base}/id/{concept}/{id}} — and resolves the collection's resource URI from the path variables
 * with the same {@link ResourceUriTemplates} arithmetic. The collection's description graph is
 * fetched through the {@link GetResourceUseCase}, the same pattern as {@link
 * DocumentEndpointHandler}, including the {@link MovedException} and {@link RemovedException}
 * handling (FR-URI-08/10): a recorded move answers {@code 301} to the new collection URL, a
 * recorded removal {@code 410} with a tombstone for a public caller and the same {@code 404} as an
 * unknown resource for any other caller.
 *
 * <p>In an RDF format the answer is the description graph plus the collection's members: every
 * {@code skos:member} triple of the description is re-rooted as a {@code hydra:member} of a {@code
 * hydra:Collection} at the request URI ({@link HydraListPage#addCollection}), without paging — the
 * description keeps its {@code skos:member} triples and the paged lists of ADR 0015 stay on the
 * document URIs. The request URI is linked to the collection with {@code foaf:primaryTopic} and
 * {@code foaf:page}, like a document (FR-URI-07). Because the graph holds a {@code
 * hydra:Collection}, the JSON-LD variants use the fixed Hydra context, like a list page (ADR 0015,
 * decision 10). As HTML the answer is a page with the collection's label and its members as links,
 * rendered from the same cached graph with the {@code collection} template; the page language is
 * negotiated like any HTML page (feature 012).
 *
 * <p>Content negotiation, profile negotiation, the entity tag and the description cache follow the
 * document endpoint (ADR 0020): one cached graph per profile and access level serves every format,
 * and a matching {@code If-None-Match} is answered with {@code 304} before anything is queried or
 * serialised.
 *
 * <p>Next to a subject-bound collection, the endpoint can carry its own SPARQL query (FR-EP-06,
 * feature 042): a {@code collection} endpoint with a configured {@code query} lists the query's
 * results, not one subject's members. The path then has no resource template; the listing runs the
 * configured query as the profile {@code list} with the paging window of ADR 0015 derived from
 * {@code _page} and the tenant's page size, and the answer is the page rendered as a {@code
 * hydra:Collection} at the list URI with its {@code hydra:PartialCollectionView}, like the paged
 * lists of a document endpoint (ADR 0015).
 */
public class CollectionEndpointHandler {

  /** The access level of an unauthenticated request (FR-AC-01). */
  private static final String PUBLIC_ACCESS_LEVEL =
      AccessLevel.PUBLIC.name().toLowerCase(Locale.ROOT);

  /**
   * Revalidation is always required: the tag decides whether the cached representation is still
   * valid, so no fixed lifetime is promised (ADR 0020, NFR-OPS-03).
   */
  private static final String CACHE_CONTROL = "public, max-age=0, must-revalidate";

  /**
   * The fixed JSON-LD context of graphs with a {@code hydra:Collection}, published by SPieGeL at
   * the tenant's base plus this path (ADR 0015, decision 10).
   */
  private static final String HYDRA_CONTEXT_PATH = "/context/hydra.jsonld";

  /** The profile that serves paged lists (ADR 0015, decision 1). */
  private static final Profile LIST_PROFILE = new Profile("list");

  private final TenantConfiguration tenant;
  private final EndpointConfiguration endpoint;
  private final GetResourceUseCase useCase;
  private final DescriptionCache descriptionCache;
  private final EntityTags entityTags;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final ProfileNegotiator profileNegotiator = new ProfileNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final RdfGraphToJenaMapper mapper = new RdfGraphToJenaMapper();
  private final Skolemizer skolemizer;
  private final FramedJsonLdWriter framedJsonLd = new FramedJsonLdWriter();
  private final SpringTemplateEngine templateEngine;
  private final MetricsRecorder metrics;
  private final VocabularyLabels vocabularyLabels;

  public CollectionEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      GetResourceUseCase useCase,
      DescriptionCache descriptionCache,
      EntityTags entityTags,
      SpringTemplateEngine templateEngine,
      MetricsRecorder metrics) {
    this.tenant = tenant;
    this.endpoint = endpoint;
    this.useCase = useCase;
    this.descriptionCache = descriptionCache;
    this.entityTags = entityTags;
    this.templateEngine = templateEngine;
    this.metrics = metrics;
    // FR-URI-04 (feature 040): blank nodes are published as the stable Skolem IRIs of the
    // tenant's genid endpoint, when it configures one.
    this.skolemizer = Skolemizer.of(tenant);
    // FR-HTML-11 (feature 027): the tenant's vocabulary extracts, parsed once and cached.
    this.vocabularyLabels = VocabularyLabels.load(tenant.labelSources());
  }

  /**
   * Handles a request that matched this endpoint's path template.
   *
   * @param pathVariables the variables of the endpoint's path template
   * @param request the incoming request, with the tenant's prefix and format suffix already
   *     stripped by the filter
   * @return the collection with its members in the negotiated variant: a Jena {@link Model} for the
   *     plain RDF formats, the framed JSON-LD document as bytes for the JSON-LD variants
   */
  public ResponseEntity<?> serve(
      @PathVariable Map<String, String> pathVariables, HttpServletRequest request) {
    long start = System.nanoTime();
    ResponseEntity<?> response = doServe(pathVariables, request);
    // NFR-OPS-05: every answered collection is timed, tagged by tenant, endpoint, format and
    // status.
    metrics.recordRequest(
        tenant.id(),
        endpoint.path(),
        formatOf(response),
        response.getStatusCode().value(),
        (System.nanoTime() - start) / 1_000_000);
    return response;
  }

  /**
   * The served format token of a response, for the metrics tags: {@code html} or a format token.
   */
  private static String formatOf(ResponseEntity<?> response) {
    org.springframework.http.MediaType contentType = response.getHeaders().getContentType();
    if (contentType == null) {
      return "none";
    }
    if (ContentNegotiator.HTML_MEDIA_TYPE.isCompatibleWith(contentType)) {
      return ContentNegotiator.HTML_TOKEN;
    }
    for (RdfFormat format : RdfFormat.values()) {
      if (format.mediaType().isCompatibleWith(contentType)) {
        return format.token();
      }
    }
    return contentType.getSubtype();
  }

  private ResponseEntity<?> doServe(Map<String, String> pathVariables, HttpServletRequest request) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD also as plain application/json, N-Triples,"
              + " RDF/XML, RDF/JSON) is acceptable to the client",
          true);
    }
    if (isQueryCollection()) {
      // FR-EP-06 (feature 042): a collection endpoint with its own query lists the query's
      // results as a paged collection, not one subject's members; its path has no resource
      // template.
      return doServeQueryCollection(pathVariables, request, negotiation);
    }
    // Feature 087 (AC-4.3): the reserved _filter.* and _sort namespace is strict. A subject-bound
    // collection configures no filter-sort, so these parameters answer the 400 problem before
    // anything is queried, like a bad _page today.
    rejectFilterSortParameters(request);
    String resourceUri = ResourceUriResolver.resolve(tenant, endpoint, pathVariables, request);
    String documentUri = tenant.base() + request.getRequestURI();
    SpResource spResource =
        toSpResource(resourceUri, pathVariables, documentUri, request.getContextPath());
    // FR-AC-01/02 (step 3): the caller's access level and UserContext come from the
    // AuthenticationFilter; the level is part of the cache key (NFR-SEC-03), so callers at
    // different levels never share a cache entry or an entity tag.
    String accessLevel = accessLevelOf(request);
    UserContext userContext = userContextOf(request);
    // FR-CN-03 (step 7): the profile is negotiated per request, like on a document endpoint.
    ProfileNegotiator.Selection profileSelection = profileNegotiator.negotiate(request, endpoint);
    Profile profile = new Profile(profileSelection.profile());
    DescriptionCache.CacheKey cacheKey =
        cacheKey(spResource, profileSelection.profile(), accessLevel);

    // ADR 0020: the tag of the negotiated variant is computed from the key, the versions and the
    // variant alone, so a matching If-None-Match is answered without a query and serialisation.
    org.springframework.http.MediaType etagMediaType =
        negotiation.html()
            ? ContentNegotiator.HTML_MEDIA_TYPE
            : negotiation.candidates().get(0).mediaType();
    String etag = entityTags.weakTag(cacheKey, etagMediaType);
    String ifNoneMatch = request.getHeader(HttpHeaders.IF_NONE_MATCH);
    if (ifNoneMatch != null && EntityTags.matches(ifNoneMatch, etag)) {
      ResponseEntity.BodyBuilder notModified =
          ResponseEntity.status(HttpStatus.NOT_MODIFIED)
              .header(HttpHeaders.ETAG, etag)
              .header(HttpHeaders.CACHE_CONTROL, cacheControlOf(accessLevel))
              .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile());
      if (!PUBLIC_ACCESS_LEVEL.equals(accessLevel)) {
        // FR-HTML-16: a non-public response is not indexed.
        notModified.header("X-Robots-Tag", "noindex");
      }
      return notModified.build();
    }

    Graph graph;
    try {
      graph = cachedGraph(cacheKey, spResource, profile, userContext);
    } catch (MovedException moved) {
      // FR-URI-08: a recorded move answers 301 to the new URI, mapped back to this endpoint's path
      // template like on a document endpoint.
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header(
              HttpHeaders.LOCATION,
              ResourceUriTemplates.documentUrlOf(tenant, endpoint, moved.newUri()))
          .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
          .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile())
          .build();
    } catch (RemovedException removed) {
      // FR-URI-10/06: a recorded removal answers 410 with a tombstone — but only to a public
      // caller; a non-public caller gets the same 404 as a resource that does not exist.
      if (!PUBLIC_ACCESS_LEVEL.equals(accessLevel)) {
        throw new ResourceNotFoundException(spResource);
      }
      return goneResponse(request, spResource, removed, negotiation, profileSelection);
    }
    Model model = mapper.toJenaModel(graph);
    // FR-URI-04 (feature 040): every blank node of the description is replaced by its stable
    // Skolem IRI, in every format — the RDF serialisations and the HTML page alike.
    model = skolemizer.skolemize(model);
    if (model.contains(
        null, model.createProperty(GetResourceService.INCOMPLETE_PREDICATE), (RDFNode) null)) {
      // NFR-OPS-09: a description that reached the ceiling is counted per tenant.
      metrics.recordIncomplete(tenant.id());
    }
    // FR-HTML-05 (feature 022): the collection's members — every skos:member of the description —
    // as a hydra:Collection at the request URI, without paging.
    Resource collection = model.createResource(resourceUri);
    List<Resource> members = membersOf(model, collection);
    HydraListPage.addCollection(model, documentUri, members);
    // FR-URI-07: the request URI is the collection's document, the collection its primary topic.
    model.add(model.createResource(documentUri), FOAF.primaryTopic, collection);
    model.add(collection, FOAF.page, model.createResource(documentUri));

    if (negotiation.html()) {
      // Feature 005 (ADR 0027): HTML is one more format of the same graph, rendered on the server
      // from the same cached graph. A subject-bound collection renders no filter/sort form
      // (feature 098): the list request is null here.
      return htmlResponse(
          request,
          model,
          resourceUri,
          members,
          cacheKey,
          negotiation,
          null,
          profileSelection,
          accessLevel,
          null,
          documentUri);
    }
    RdfFormat.Variant variant = chooseWritableFormat(negotiation, model);
    String contextUri = HydraListPage.isListPage(model) ? hydraContextUri() : contextUri();
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(variant.mediaType())
            .header(HttpHeaders.ETAG, entityTags.weakTag(cacheKey, variant.mediaType()))
            .header(HttpHeaders.CACHE_CONTROL, cacheControlOf(accessLevel))
            .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile())
            .header(
                HttpHeaders.LINK,
                linkHeaders(request, variant, contextUri, null).toArray(new String[0]))
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
            .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Link, Location, Content-Location");
    if (profileSelection.byHeader()) {
      // FR-CN-06: a profile negotiated from the header varies with it.
      response.header(HttpHeaders.VARY, ProfileNegotiator.ACCEPT_PROFILE_HEADER);
    }
    if (!PUBLIC_ACCESS_LEVEL.equals(accessLevel)) {
      response.header("X-Robots-Tag", "noindex");
    }
    if (negotiation.byAccept()) {
      // AC-3.7: a response negotiated by Accept varies with it and points at the format-specific
      // URL; a format-specific URL carries neither (AC-3.8).
      response
          .header(HttpHeaders.VARY, HttpHeaders.ACCEPT)
          .header(HttpHeaders.CONTENT_LOCATION, suffixUrl(request, variant.format(), null));
    }
    // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    if (variant.format() == RdfFormat.JSON_LD) {
      // ADR 0017, amended 2026-12-17: the JSON-LD variants are framed; ADR 0015, decision 10: a
      // graph with a hydra:Collection uses the fixed Hydra context instead of the tenant's.
      return HeadContentLength.respond(
          response,
          request,
          framedJsonLd.write(model, documentUri, contextUri).getBytes(StandardCharsets.UTF_8));
    }
    return HeadContentLength.respond(response, request, model, variant.mediaType());
  }

  /**
   * Whether this collection endpoint lists a configured query's results (FR-EP-06, feature 042)
   * instead of one subject's members.
   */
  private boolean isQueryCollection() {
    return endpoint.query() != null && !endpoint.query().isBlank();
  }

  /**
   * Serves a query collection (FR-EP-06, feature 042): the endpoint's configured query runs as the
   * profile {@code list} — the bootstrap registers it in the query catalog under that profile —
   * with the paging window of ADR 0015 derived from {@code _page} and the tenant's page size,
   * exactly like the paged lists of a document endpoint. The answer is the page graph rendered as a
   * {@code hydra:Collection} at the list URI (the request URI plus the canonical {@code _page}
   * parameter) with its {@code hydra:PartialCollectionView}. There is no subject resource, so no
   * resource template, no {@code foaf:primaryTopic} and no move or removal mapping; a move or
   * removal the query itself records about the request URI is answered like on a subject-bound
   * collection.
   */
  private ResponseEntity<?> doServeQueryCollection(
      Map<String, String> pathVariables,
      HttpServletRequest request,
      ContentNegotiator.Negotiation negotiation) {
    // Feature 087 (ADR 0115): the list request carries the endpoint's configured _filter.* and
    // _sort parameters next to _page and _search; invalid ones answer 400 here, before any query.
    ListRequest list = ListRequest.ofQueryCollection(request, endpoint);
    String documentUri = tenant.base() + request.getRequestURI();
    String collectionUri = list.uri(documentUri);
    SpResource spResource =
        queryResource(pathVariables, list, documentUri, collectionUri, request.getContextPath());
    // FR-AC-01/02 (step 3): the caller's access level and UserContext come from the
    // AuthenticationFilter; the level is part of the cache key (NFR-SEC-03), so callers at
    // different levels never share a cache entry or an entity tag.
    String accessLevel = accessLevelOf(request);
    UserContext userContext = userContextOf(request);
    // FR-CN-03 (step 7): the profile is negotiated per request, like on a document endpoint.
    ProfileNegotiator.Selection profileSelection = profileNegotiator.negotiate(request, endpoint);
    DescriptionCache.CacheKey cacheKey = cacheKey(spResource, listProfileKey(list), accessLevel);

    // ADR 0020: the tag of the negotiated variant is computed from the key, the versions and the
    // variant alone, so a matching If-None-Match is answered without a query and serialisation.
    org.springframework.http.MediaType etagMediaType =
        negotiation.html()
            ? ContentNegotiator.HTML_MEDIA_TYPE
            : negotiation.candidates().get(0).mediaType();
    String etag = entityTags.weakTag(cacheKey, etagMediaType);
    String ifNoneMatch = request.getHeader(HttpHeaders.IF_NONE_MATCH);
    if (ifNoneMatch != null && EntityTags.matches(ifNoneMatch, etag)) {
      ResponseEntity.BodyBuilder notModified =
          ResponseEntity.status(HttpStatus.NOT_MODIFIED)
              .header(HttpHeaders.ETAG, etag)
              .header(HttpHeaders.CACHE_CONTROL, cacheControlOf(accessLevel))
              .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile());
      if (!PUBLIC_ACCESS_LEVEL.equals(accessLevel)) {
        // FR-HTML-16: a non-public response is not indexed.
        notModified.header("X-Robots-Tag", "noindex");
      }
      return notModified.build();
    }

    Graph graph;
    try {
      graph = cachedGraph(cacheKey, spResource, LIST_PROFILE, userContext);
    } catch (MovedException moved) {
      // FR-URI-08: a recorded move answers 301 to the new URI; without a resource template the new
      // URI itself is the location.
      return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
          .header(
              HttpHeaders.LOCATION,
              ResourceUriTemplates.documentUrlOf(tenant, endpoint, moved.newUri()))
          .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
          .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile())
          .build();
    } catch (RemovedException removed) {
      // FR-URI-10/06: a recorded removal answers 410 with a tombstone — but only to a public
      // caller; a non-public caller gets the same 404 as a resource that does not exist.
      if (!PUBLIC_ACCESS_LEVEL.equals(accessLevel)) {
        throw new ResourceNotFoundException(spResource);
      }
      return goneResponse(request, spResource, removed, negotiation, profileSelection);
    }
    Model model = mapper.toJenaModel(graph);
    if (model.contains(
        null, model.createProperty(GetResourceService.INCOMPLETE_PREDICATE), (RDFNode) null)) {
      // NFR-OPS-09: a description that reached the ceiling is counted per tenant.
      metrics.recordIncomplete(tenant.id());
    }
    // ADR 0015: the page is rendered as a hydra:Collection at the list URI, with the view that
    // links the first, previous and next pages; the store's has-more marker is consumed here.
    HydraListPage.render(model, collectionUri, list, documentUri);
    List<Resource> members = hydraMembersOf(model, collectionUri);
    List<String> memberOrder = memberOrderOf(graph, members);
    String listQuery = list.query();

    if (negotiation.html()) {
      // Feature 005 (ADR 0027): HTML is one more format of the same graph, rendered on the server
      // from the same cached graph. Feature 098 (ADR 0126): the list request and the document URI
      // feed the filter/sort form model of the page.
      return htmlResponse(
          request,
          model,
          collectionUri,
          members,
          cacheKey,
          negotiation,
          listQuery,
          profileSelection,
          accessLevel,
          list,
          documentUri,
          memberOrder);
    }
    RdfFormat.Variant variant = chooseWritableFormat(negotiation, model);
    String contextUri = HydraListPage.isListPage(model) ? hydraContextUri() : contextUri();
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(variant.mediaType())
            .header(HttpHeaders.ETAG, entityTags.weakTag(cacheKey, variant.mediaType()))
            .header(HttpHeaders.CACHE_CONTROL, cacheControlOf(accessLevel))
            .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile())
            .header(
                HttpHeaders.LINK,
                linkHeaders(request, variant, contextUri, listQuery).toArray(new String[0]))
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
            .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Link, Location, Content-Location");
    if (profileSelection.byHeader()) {
      // FR-CN-06: a profile negotiated from the header varies with it.
      response.header(HttpHeaders.VARY, ProfileNegotiator.ACCEPT_PROFILE_HEADER);
    }
    if (!PUBLIC_ACCESS_LEVEL.equals(accessLevel)) {
      response.header("X-Robots-Tag", "noindex");
    }
    if (negotiation.byAccept()) {
      // AC-3.7: a response negotiated by Accept varies with it and points at the format-specific
      // URL; a format-specific URL carries neither (AC-3.8).
      response
          .header(HttpHeaders.VARY, HttpHeaders.ACCEPT)
          .header(HttpHeaders.CONTENT_LOCATION, suffixUrl(request, variant.format(), listQuery));
    }
    // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    if (variant.format() == RdfFormat.JSON_LD) {
      // ADR 0017, amended 2026-12-17: the JSON-LD variants are framed; ADR 0015, decision 10: a
      // graph with a hydra:Collection uses the fixed Hydra context instead of the tenant's.
      return HeadContentLength.respond(
          response,
          request,
          framedJsonLd
              .write(model, collectionUri, contextUri, memberOrder)
              .getBytes(StandardCharsets.UTF_8));
    }
    return HeadContentLength.respond(response, request, model, variant.mediaType());
  }

  /**
   * The {@link SpResource} of a query collection's page (ADR 0031, decision 11): there is no
   * subject resource, so the namespace, pad and local id are split from the request URI itself, and
   * the resource IRI the SPARQL side binds as {@code ?resource} is the request URI. The variables
   * carry the SPARQL-side contract of a paged list (ADR 0015, decision 3): {@code collection} is
   * the list URI, {@code page} and {@code pageSize} the paging window.
   *
   * <p>Feature 087 (ADR 0115) grows the contract with the endpoint's configured filter-sort group:
   * each filter value travels under its configured variable name with a datatype prefix ({@code
   * integer:year} → {@code 2024}), which the SPARQL side binds as the matching RDF term; an {@code
   * iri} value is first expanded with the tenant's prefix map, like a {@code _property} value; the
   * {@code _search} keyword travels as the existing {@code search} variable whenever present,
   * opt-in by the query; and the effective sort travels as the reserved {@code sort} variable,
   * holding the clause text ({@code ?date}, {@code DESC(?date)}) that the SPARQL side substitutes
   * textually into the query's {@code ORDER BY ?sort} placeholder. Client input never reaches query
   * text: filter values are substituted as escaped terms through the existing parameterized
   * substitution, and the sort clause is assembled only from the validated configuration and the
   * closed direction keyword.
   */
  private SpResource queryResource(
      Map<String, String> pathVariables,
      ListRequest list,
      String documentUri,
      String collectionUri,
      String contextPath) {
    // Feature 087 follow-up of A5: a client value in the request target that makes the document
    // URI unparseable is refused as a client error (400 invalid-request); a misconfigured base,
    // context path or static path prefix keeps the server-error mapping
    // (ResourceUriTemplates.parseDocumentUri, skeleton extended with the endpoint's static path
    // context per the ADR 0115 residual).
    URI uri = ResourceUriTemplates.parseDocumentUri(tenant, endpoint, contextPath, documentUri);
    ResourceUriTemplates.ResourceUriSplit split = ResourceUriTemplates.split(uri);
    Map<String, String> variables = new LinkedHashMap<>(pathVariables);
    variables.put("describes", endpoint.describes() != null ? endpoint.describes() : "resource");
    variables.put("document", documentUri);
    variables.put("collection", collectionUri);
    variables.put("page", String.valueOf(list.page()));
    variables.put("pageSize", String.valueOf(tenant.pageSize()));
    FilterSortConfiguration filterSort = endpoint.filterSort();
    if (filterSort != null) {
      list.filters()
          .forEach(
              (name, value) -> {
                FilterConfiguration filter = filterSort.filters().get(name);
                if (filter == null) {
                  // ofQueryCollection already refused the unknown name; this guard keeps the
                  // encoding total if the record was built another way.
                  throw new InvalidRequestException(
                      "Unknown filter '" + name + "': this endpoint does not configure it");
                }
                variables.put(
                    filter.datatype() + ":" + filter.variable(),
                    "iri".equals(filter.datatype()) ? expandIriFilterValue(value) : value);
              });
    }
    if (list.search() != null) {
      // Feature 087: _search passes through whenever present, opt-in by the query referencing
      // ?search; the SPARQL side binds it as a plain literal, so it cannot inject query syntax.
      variables.put("search", list.search());
    }
    if (list.sort() != null && filterSort != null) {
      variables.put("sort", sortClause(filterSort, list.sort()));
    }
    return new SpResource(
        split.namespace(),
        split.pad(),
        split.localid(),
        "collection",
        variables,
        tenant.id() + ":" + endpoint.path());
  }

  /**
   * The sort clause substituted into the query's {@code ORDER BY ?sort} placeholder (feature 087,
   * ADR 0115), built only from the validated configuration and the closed direction keyword: the
   * configured {@code asc} renders as the bare variable ({@code ?date}), the configured {@code
   * desc} as {@code DESC(?date)}, and a leading {@code -} on the requested sort reverses the
   * configured direction ({@code ASC(?date)} for a reversed {@code desc}).
   */
  private static String sortClause(FilterSortConfiguration filterSort, String sort) {
    boolean reversed = sort.startsWith("-");
    String name = reversed ? sort.substring(1) : sort;
    SortConfiguration sortConfiguration = filterSort.sorts().get(name);
    if (sortConfiguration == null) {
      // ofQueryCollection already refused the unknown name; this guard keeps the clause total.
      throw new InvalidRequestException(
          "Unknown sort '" + name + "': this endpoint does not configure it");
    }
    boolean desc = "desc".equals(sortConfiguration.direction());
    if (!reversed) {
      return desc
          ? "DESC(?" + sortConfiguration.variable() + ")"
          : "?" + sortConfiguration.variable();
    }
    return desc
        ? "ASC(?" + sortConfiguration.variable() + ")"
        : "DESC(?" + sortConfiguration.variable() + ")";
  }

  /**
   * Expands an {@code iri} filter value to a full IRI (feature 087, AC-1.3): a prefixed name is
   * expanded with the tenant's prefix map, like a {@code _property} value; any other value must
   * already be an absolute IRI.
   *
   * @throws InvalidListParameterException when the prefix is not configured ({@link
   *     Reason#UNKNOWN_PREFIX}) or the value is not an absolute IRI after expansion ({@link
   *     Reason#INVALID_FILTER_VALUE}) — feature 098 (ADR 0126) raises the subtype so an HTML client
   *     gets the friendly error page; the machine answer is unchanged
   */
  private String expandIriFilterValue(String value) {
    String expanded = value;
    if (ListRequest.PREFIXED_NAME.matcher(value).matches()) {
      int colon = value.indexOf(':');
      String namespace = tenant.prefixes().get(value.substring(0, colon));
      if (namespace == null) {
        throw new InvalidListParameterException(
            Reason.UNKNOWN_PREFIX, "Unknown prefix in '" + value + "'");
      }
      expanded = namespace + value.substring(colon + 1);
    }
    try {
      if (!URI.create(expanded).isAbsolute()) {
        throw new InvalidListParameterException(
            Reason.INVALID_FILTER_VALUE,
            "The iri filter value must be an absolute IRI after expansion: " + value);
      }
    } catch (IllegalArgumentException exception) {
      throw new InvalidListParameterException(
          Reason.INVALID_FILTER_VALUE,
          "The iri filter value must be an absolute IRI after expansion: " + value);
    }
    return expanded;
  }

  /**
   * Refuses the reserved {@code _filter.*} and {@code _sort} parameters on an endpoint that
   * configures no {@code filter-sort} group (feature 087, AC-4.3): the namespace is strict, so a
   * silently dropped filter cannot mislead the client about what the list contains.
   *
   * @throws InvalidListParameterException {@link Reason#NOT_CONFIGURED} when the request carries
   *     any of these parameters — feature 098 (ADR 0126) raises the subtype so an HTML client gets
   *     the friendly error page; the machine answer is unchanged
   */
  private static void rejectFilterSortParameters(HttpServletRequest request) {
    if (request.getParameter("_sort") != null) {
      throw new InvalidListParameterException(
          Reason.NOT_CONFIGURED,
          "The _sort parameter requires a query collection with a filter-sort configuration");
    }
    java.util.Enumeration<String> parameterNames = request.getParameterNames();
    while (parameterNames.hasMoreElements()) {
      String name = parameterNames.nextElement();
      if (name.startsWith(ListRequest.FILTER_PREFIX)) {
        throw new InvalidListParameterException(
            Reason.NOT_CONFIGURED,
            "The "
                + name
                + " parameter requires a query collection with a filter-sort configuration");
      }
    }
  }

  /**
   * The profile string of the cache key of a query collection's page: the profile name {@code list}
   * followed by the list's canonical query string (feature 087, AC-3.2/3.3), so that the key — and
   * with it the entity tag — differs per filter, sort, keyword and page combination, like the list
   * keys of a document endpoint. A bare request and an explicit {@code _page=1} share one entry,
   * because the canonical query string omits the page on page 1 (AC-3.4). The profile passed to the
   * use case itself stays plain {@code list}.
   */
  private static String listProfileKey(ListRequest list) {
    return LIST_PROFILE.name() + ":" + list.query();
  }

  /** The members of a rendered page: the objects of its {@code hydra:member} triples. */
  private static List<Resource> hydraMembersOf(Model model, String collectionUri) {
    Resource collection = model.createResource(collectionUri);
    List<Resource> members = new ArrayList<>();
    for (Statement statement :
        model
            .listStatements(
                collection, model.createProperty(HydraListPage.NS, "member"), (RDFNode) null)
            .toList()) {
      if (statement.getObject().isResource()) {
        members.add(statement.getObject().asResource());
      }
    }
    return members;
  }

  /**
   * The captured order intersected with the actual named members of this page (feature 099, ADR
   * 0127). Capture can contain members from other subjects or entries absent from this page, and
   * blank nodes must not leak into this rendering. The current over-ceiling rebuild drops the whole
   * carrier before this method; a plain graph or an empty carrier preserves the existing behaviour.
   */
  static List<String> memberOrderOf(Graph graph, List<Resource> actualMembers) {
    if (!(graph instanceof ListPageGraph listPage) || listPage.memberOrder().isEmpty()) {
      return List.of();
    }
    Set<String> actualNamedMembers = new HashSet<>();
    for (Resource member : actualMembers) {
      if (member.isURIResource()) {
        actualNamedMembers.add(member.getURI());
      }
    }
    return listPage.memberOrder().stream().filter(actualNamedMembers::contains).distinct().toList();
  }

  /** The members of the collection: the objects of its {@code skos:member} triples. */
  private static List<Resource> membersOf(Model model, Resource collection) {
    List<Resource> members = new ArrayList<>();
    for (Statement statement :
        model.listStatements(collection, SKOS.member, (RDFNode) null).toList()) {
      if (statement.getObject().isResource()) {
        members.add(statement.getObject().asResource());
      }
    }
    return members;
  }

  /**
   * Renders the collection page as HTML (feature 005, ADR 0027): the same graph, the same cache
   * entry, the same entity tag per variant; the {@code .html} suffix URL as {@code
   * Content-Location} when negotiated by {@code Accept}. The {@code listQuery} is the canonical
   * query string of a query collection's page (FR-EP-06, feature 042), {@code null} for a
   * subject-bound collection. Feature 098 (ADR 0126): {@code list} is the parsed list request of a
   * query collection and {@code documentUri} its suffix-stripped document URI — together they feed
   * the filter/sort form model; both are {@code null} for a subject-bound collection, which renders
   * no form. Feature 099 (ADR 0127): the overload above delegates with an empty {@code memberOrder}
   * for that subject-bound path; only the query-collection call supplies a captured order.
   */
  private ResponseEntity<?> htmlResponse(
      HttpServletRequest request,
      Model model,
      String resourceUri,
      List<Resource> members,
      DescriptionCache.CacheKey cacheKey,
      ContentNegotiator.Negotiation negotiation,
      String listQuery,
      ProfileNegotiator.Selection profileSelection,
      String accessLevel,
      ListRequest list,
      String documentUri) {
    // Subject-bound collections keep the original no-order path (feature 099 scope gate).
    return htmlResponse(
        request,
        model,
        resourceUri,
        members,
        cacheKey,
        negotiation,
        listQuery,
        profileSelection,
        accessLevel,
        list,
        documentUri,
        List.of());
  }

  private ResponseEntity<?> htmlResponse(
      HttpServletRequest request,
      Model model,
      String resourceUri,
      List<Resource> members,
      DescriptionCache.CacheKey cacheKey,
      ContentNegotiator.Negotiation negotiation,
      String listQuery,
      ProfileNegotiator.Selection profileSelection,
      String accessLevel,
      ListRequest list,
      String documentUri,
      List<String> memberOrder) {
    // FR-HTML-12 (step 7a): the page language comes from ?lang=, then Accept-Language, then the
    // tenant's default; it affects rendering only, never the cache key.
    LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
    Map<String, Object> view =
        collectionView(
            model,
            resourceUri,
            members,
            language.language(),
            list,
            documentUri,
            memberOrder,
            LicenceResolver.licenceOf(request));
    // FR-HTML-04 (feature 017): the page carries its data — subject IRI, alternate links, JSON-LD.
    HtmlEmbed.enrich(view, model, request, resourceUri, tenant);
    String html = templateEngine.process("collection", new Context(Locale.ENGLISH, view));
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
            .header(
                HttpHeaders.ETAG, entityTags.weakTag(cacheKey, ContentNegotiator.HTML_MEDIA_TYPE))
            .header(HttpHeaders.CACHE_CONTROL, cacheControlOf(accessLevel))
            .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile())
            .header(
                HttpHeaders.LINK,
                linkHeaders(request, null, contextUri(), listQuery).toArray(new String[0]))
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
            .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Link, Location, Content-Location")
            // script-src 'unsafe-inline' allows the embedded JSON-LD block (FR-HTML-04).
            // form-action 'self' (feature 098, ADR 0126) restricts form submissions to the same
            // origin — the form action is the same-origin document URI; form-action does not fall
            // back to default-src. Harmless on the pages without a form.
            .header(
                "Content-Security-Policy",
                "default-src 'self'; script-src 'unsafe-inline'; form-action 'self'")
            .header(HttpHeaders.CONTENT_LANGUAGE, language.language());
    if (profileSelection.byHeader()) {
      response.header(HttpHeaders.VARY, ProfileNegotiator.ACCEPT_PROFILE_HEADER);
    }
    if (language.byHeader()) {
      response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
    }
    if (!PUBLIC_ACCESS_LEVEL.equals(accessLevel)) {
      response.header("X-Robots-Tag", "noindex");
    }
    if (negotiation.byAccept()) {
      response
          .header(HttpHeaders.VARY, HttpHeaders.ACCEPT)
          .header(HttpHeaders.CONTENT_LOCATION, htmlUrl(request, listQuery));
    }
    // AC-3.10, FR-CN-09 (feature 047): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, html);
  }

  /**
   * The template model of the collection page: the collection's label as the title and its members
   * as links, each with its label chosen by the tenant's language priority (FR-HTML-10/12), like on
   * a document page.
   *
   * <p>Feature 084 (FR-HTML-12, interface texts phase 3, ADR 0112): the fixed texts of the
   * collection template — the members heading, the empty-collection note and the licence label —
   * follow the negotiated page language through {@link InterfaceTexts}, carried on the view as the
   * {@code texts} map, the same mechanism feature 074 wired into {@link HtmlView}. The base bundle
   * holds the current words, so a page in a language without a bundle renders byte-identical to
   * before; since feature 078 (ADR 0106) the default language nl renders Dutch on purpose. Every
   * key is always present: SpEL map access fails on absent keys.
   *
   * <p>Feature 098 (ADR 0126): a query collection with a {@code filter-sort} group also carries the
   * {@code filterSortForm} model — {@code null} for a subject-bound collection ({@code list} is
   * {@code null}) and for a query collection without the group, so those pages render no form
   * section. Honest note: their rendered HTML differs from before feature 098 only by the
   * whitespace lines of the conditionally removed section (verified empirically); no test pins
   * exact page bytes. The form makes no assumption about the within-page member order and adds no
   * "sorted" labelling. Feature 099 (ADR 0127) supplies the optional {@code memberOrder} separately
   * for a query collection; unlisted members keep the existing URI order and subject-bound
   * collections pass no order.
   */
  private Map<String, Object> collectionView(
      Model model,
      String resourceUri,
      List<Resource> members,
      String pageLang,
      ListRequest list,
      String documentUri,
      List<String> memberOrder,
      String licence) {
    Map<String, Object> view = new LinkedHashMap<>();
    List<String> priority = tenant.languages();
    Resource collection = model.createResource(resourceUri);
    view.put("pageLang", pageLang);
    view.put("resourceUri", resourceUri);
    view.put(
        "title",
        HtmlView.labelOf(model, collection, priority, vocabularyLabels, tenant.prefixes()));
    view.put("licence", licence);
    InterfaceTexts texts = InterfaceTexts.of(pageLang);
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("membersLabel", texts.text(InterfaceTexts.MEMBERS_LABEL));
    textLabels.put("collectionEmpty", texts.text(InterfaceTexts.COLLECTION_EMPTY));
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    // Feature 089 (ADR 0117, decision 4): the skip link's text is an interface text too.
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    view.put("texts", textLabels);
    // Feature 098 (ADR 0126): the filter/sort form of a query collection, when configured.
    view.put("filterSortForm", filterSortFormOf(list, documentUri, pageLang));
    List<Map<String, String>> memberViews = new ArrayList<>();
    for (Resource member : members) {
      if (!member.isURIResource()) {
        continue;
      }
      Map<String, String> entry = new LinkedHashMap<>();
      entry.put("uri", member.getURI());
      entry.put(
          "label", HtmlView.labelOf(model, member, priority, vocabularyLabels, tenant.prefixes()));
      memberViews.add(entry);
    }
    // The existing URI order is the baseline and the suffix order. A non-empty carrier ranks only
    // the listed prefix; List.sort is stable, so every unlisted member keeps that baseline order.
    memberViews.sort(Comparator.comparing(entry -> entry.get("uri")));
    if (!memberOrder.isEmpty()) {
      Map<String, Integer> ranks = new LinkedHashMap<>();
      for (int index = 0; index < memberOrder.size(); index++) {
        ranks.putIfAbsent(memberOrder.get(index), index);
      }
      memberViews.sort(
          Comparator.comparingInt(
              (Map<String, String> entry) ->
                  ranks.getOrDefault(entry.get("uri"), Integer.MAX_VALUE)));
    }
    view.put("members", memberViews);
    return view;
  }

  /**
   * The filter/sort form model of a query collection page (feature 098, ADR 0126), or {@code null}
   * when the page renders no form: a subject-bound collection ({@code list} is {@code null}) or a
   * query collection without a {@code filter-sort} group. Each capability appears only when
   * configured: the filter inputs iff {@code filters} is non-empty, the sort selector iff {@code
   * sorts} is non-empty, the keyword input iff {@code search-enabled} is true. The template only
   * iterates the exposed lists and renders names and values; it never assembles query strings — the
   * seam a later multi-value or multi-field UI reuses.
   *
   * <p>The form is a plain GET form (no JavaScript, NFR-UI-04): its action is the suffix-stripped
   * document URI without query string — the same action the document search form uses (feature 041)
   * — and its fields are the canonical list parameters themselves, so no hidden inputs are needed.
   * A submit carries no {@code _page}, so any change restarts at page 1. The current values prefill
   * the controls: the raw filter values, the effective sort ({@code list.sort()}, the requested
   * name or the applied default) and the keyword.
   */
  private Map<String, Object> filterSortFormOf(
      ListRequest list, String documentUri, String pageLang) {
    FilterSortConfiguration filterSort = endpoint.filterSort();
    if (list == null || filterSort == null) {
      return null;
    }
    InterfaceTexts texts = InterfaceTexts.of(pageLang);
    Map<String, Object> form = new LinkedHashMap<>();
    form.put("action", documentUri);
    form.put("heading", texts.text(InterfaceTexts.FILTER_SORT_HEADING));
    form.put("applyLabel", texts.text(InterfaceTexts.FILTER_SORT_APPLY));
    List<Map<String, String>> fields = new ArrayList<>();
    // Sorted by name, so the rendered form is deterministic whatever map the configuration maps to.
    new TreeMap<>(filterSort.filters())
        .forEach(
            (name, filter) -> {
              Map<String, String> field = new LinkedHashMap<>();
              // The validator's name pattern [A-Za-z][A-Za-z0-9_-]* is id-safe.
              field.put("id", "filter-" + name);
              field.put("name", ListRequest.FILTER_PREFIX + name);
              field.put("label", labelOf(filter.label(), name));
              field.put("type", inputTypeOf(filter.datatype()));
              field.put("value", list.filters().getOrDefault(name, ""));
              fields.add(field);
            });
    form.put("filters", fields);
    if (filterSort.sorts().isEmpty()) {
      form.put("sort", null);
    } else {
      Map<String, Object> sort = new LinkedHashMap<>();
      sort.put("id", "sort");
      sort.put("name", "_sort");
      sort.put("label", texts.text(InterfaceTexts.FILTER_SORT_SORT_LABEL));
      List<Map<String, Object>> options = new ArrayList<>();
      options.add(
          sortOption("", texts.text(InterfaceTexts.FILTER_SORT_DEFAULT_ORDER), list.sort()));
      new TreeMap<>(filterSort.sorts())
          .forEach(
              (name, sortConfiguration) -> {
                boolean desc = "desc".equals(sortConfiguration.direction());
                String label = labelOf(sortConfiguration.label(), name);
                // The direction is conveyed in the option text, not by the value alone (WCAG):
                // the configured direction for <name>, the reversed one for -<name>.
                options.add(
                    sortOption(
                        name,
                        label
                            + " ("
                            + texts.text(
                                desc
                                    ? InterfaceTexts.SORT_DIRECTION_DESCENDING
                                    : InterfaceTexts.SORT_DIRECTION_ASCENDING)
                            + ")",
                        list.sort()));
                options.add(
                    sortOption(
                        "-" + name,
                        label
                            + " ("
                            + texts.text(
                                desc
                                    ? InterfaceTexts.SORT_DIRECTION_ASCENDING
                                    : InterfaceTexts.SORT_DIRECTION_DESCENDING)
                            + ")",
                        list.sort()));
              });
      sort.put("options", options);
      form.put("sort", sort);
    }
    if (filterSort.searchEnabled()) {
      Map<String, String> search = new LinkedHashMap<>();
      search.put("id", "search");
      search.put("name", "_search");
      // The search input reuses the existing list-search label of feature 074.
      search.put("label", texts.text(InterfaceTexts.LIST_SEARCH_LABEL));
      search.put("value", list.search() != null ? list.search() : "");
      form.put("search", search);
    } else {
      form.put("search", null);
    }
    return form;
  }

  /** One sort option: its value, its text and whether it is the current sort (prefilled). */
  private static Map<String, Object> sortOption(String value, String label, String currentSort) {
    Map<String, Object> option = new LinkedHashMap<>();
    option.put("value", value);
    option.put("label", label);
    option.put("selected", value.equals(currentSort));
    return option;
  }

  /**
   * The label of a form field (feature 098, ADR 0126): the configured human-readable label — a
   * single string, multilingual labels are deferred — or the technical parameter name when none is
   * configured.
   */
  private static String labelOf(String label, String name) {
    return label != null ? label : name;
  }

  /**
   * The input type of a filter field, a progressive hint per datatype (NFR-UI-04): {@code integer}
   * → {@code number}, {@code date} → {@code date} (submits ISO, matching the lexical check), else
   * {@code text}. The server-side lexical check stays authoritative.
   */
  private static String inputTypeOf(String datatype) {
    return switch (datatype == null ? FilterConfiguration.DEFAULT_DATATYPE : datatype) {
      case "integer" -> "number";
      case "date" -> "date";
      default -> "text";
    };
  }

  /**
   * The tenant's context URI: its base followed by the configured context path, or {@code null}
   * when the tenant configures no JSON-LD context.
   */
  private String contextUri() {
    String path = tenant.jsonLdContext();
    if (path == null || path.isBlank()) {
      return null;
    }
    return tenant.base() + (path.startsWith("/") ? path : "/" + path);
  }

  /**
   * The fixed context URI of a graph with a {@code hydra:Collection} (ADR 0015, decision 10): the
   * tenant's base plus {@code /context/hydra.jsonld}, published by SPieGeL itself.
   */
  private String hydraContextUri() {
    return tenant.base() + HYDRA_CONTEXT_PATH;
  }

  /**
   * Returns the cached graph, querying the use case only on a miss and storing its result in the
   * cache (ADR 0020, decision 1). The media type is not part of the key, so the first format asked
   * for fills the entry for every format of the profile. The put also registers the reloader that
   * fetches this description again (NFR-PERF-02, feature 048, ADR 0075): a cache with background
   * refresh reloads the entry before it expires, so a request never waits for the store; a cache
   * without one ignores the reloader (the port's default put).
   */
  private Graph cachedGraph(
      DescriptionCache.CacheKey cacheKey,
      SpResource spResource,
      Profile profile,
      UserContext userContext) {
    return descriptionCache
        .get(cacheKey)
        .orElseGet(
            () -> {
              Graph graph = useCase.getResourceDescription(userContext, spResource, profile);
              descriptionCache.put(
                  cacheKey,
                  graph,
                  () -> useCase.getResourceDescription(userContext, spResource, profile));
              return graph;
            });
  }

  /**
   * The cache key of the collection (ADR 0020): tenant, endpoint, the resource's
   * namespace/pad/localid, profile and access level. The endpoint key is the resource's {@code
   * configid}, {@code tenantId:path}.
   */
  private DescriptionCache.CacheKey cacheKey(
      SpResource spResource, String profileKey, String accessLevel) {
    return new DescriptionCache.CacheKey(
        tenant.id(),
        spResource.configid(),
        spResource.namespace(),
        spResource.pad(),
        spResource.localid(),
        profileKey,
        accessLevel);
  }

  /** The caller's access level from the {@link AuthenticationFilter}, {@code public} by default. */
  private static String accessLevelOf(HttpServletRequest request) {
    Object attribute = request.getAttribute(AuthenticationFilter.ACCESS_LEVEL_ATTRIBUTE);
    return attribute instanceof String level && !level.isBlank() ? level : PUBLIC_ACCESS_LEVEL;
  }

  /**
   * The caller's {@link UserContext} from the {@link AuthenticationFilter}, anonymous by default.
   */
  private static UserContext userContextOf(HttpServletRequest request) {
    Object attribute = request.getAttribute(AuthenticationFilter.USER_CONTEXT_ATTRIBUTE);
    return attribute instanceof UserContext userContext
        ? userContext
        : UserContext.of("anonymous", Set.of());
  }

  /**
   * The {@code 410 Gone} answer with a short tombstone (FR-URI-10): the removal triple in RDF, or
   * an HTML page saying what happened, without the old data.
   */
  private ResponseEntity<?> goneResponse(
      HttpServletRequest request,
      SpResource spResource,
      RemovedException removed,
      ContentNegotiator.Negotiation negotiation,
      ProfileNegotiator.Selection profileSelection) {
    String resourceUri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    Model tombstone = ModelFactory.createDefaultModel();
    Resource subject = tombstone.createResource(resourceUri);
    tombstone.add(
        subject,
        tombstone.createProperty(RemovedException.REMOVED_PREDICATE),
        tombstone.createLiteral(removed.removedAt() != null ? removed.removedAt() : "true"));
    if (negotiation.html()) {
      return HtmlErrorPages.render(
          templateEngine,
          request,
          HttpStatus.GONE,
          "Gone",
          "This resource was removed and its URI will not be reused.",
          RequestIdFilter.instanceOf(request).toString());
    }
    RdfFormat.Variant variant =
        negotiation.candidates().isEmpty()
            ? new RdfFormat.Variant(RdfFormat.TURTLE)
            : negotiation.candidates().get(0);
    return ResponseEntity.status(HttpStatus.GONE)
        .contentType(variant.mediaType())
        .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
        .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile())
        .body(tombstone);
  }

  /**
   * The {@code Cache-Control} of a collection: public responses may be revalidated; a non-public
   * level's response is {@code private} (NFR-SEC-03) and tells crawlers not to index it
   * (FR-HTML-16, {@code X-Robots-Tag}).
   */
  private static String cacheControlOf(String accessLevel) {
    return PUBLIC_ACCESS_LEVEL.equals(accessLevel)
        ? CACHE_CONTROL
        : "private, max-age=0, must-revalidate";
  }

  /**
   * Picks the first candidate that the graph can be written in. RDF/XML is checked before anything
   * is sent, because Jena's RDF/XML writer fails on predicates that are not valid XML; when RDF/XML
   * was only negotiated among other acceptable formats, the next acceptable format is chosen
   * instead (AC-3.15).
   *
   * @throws NotAcceptableException when every candidate is an RDF/XML the graph cannot be expressed
   *     in (AC-3.14)
   */
  private RdfFormat.Variant chooseWritableFormat(
      ContentNegotiator.Negotiation negotiation, Model model) {
    for (RdfFormat.Variant candidate : negotiation.candidates()) {
      if (candidate.format().lang() != Lang.RDFXML || canBeWrittenAsRdfXml(model)) {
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

  /**
   * The {@code Link} header values: an {@code alternate} for each of the five formats (AC-3.9), and
   * for the plain JSON variant of JSON-LD also the context, as JSON-LD 1.1 allows for a document
   * served as {@code application/json} (ADR 0017, decision 6).
   */
  private List<String> linkHeaders(
      HttpServletRequest request, RdfFormat.Variant variant, String contextUri, String listQuery) {
    List<String> links = new ArrayList<>(alternateLinks(request, listQuery));
    String licence = LicenceResolver.licenceOf(request);
    if (licence != null) {
      // FR-META-02: the licence rides along in the Link header (the filter's own licence header is
      // replaced when this header is written, so it is repeated here).
      links.add("<" + licence + ">; rel=\"license\"");
    }
    if (variant != null && variant.plainJson() && contextUri != null) {
      links.add("<" + contextUri + ">; rel=\"http://www.w3.org/ns/json-ld#context\"");
    }
    return links;
  }

  /** The {@code Link} header values with an {@code alternate} for each of the five formats. */
  private List<String> alternateLinks(HttpServletRequest request, String listQuery) {
    List<String> links = new ArrayList<>();
    for (RdfFormat format : RdfFormat.values()) {
      links.add(
          "<"
              + suffixUrl(request, format, listQuery)
              + ">; rel=\"alternate\"; type=\""
              + format.mediaType()
              + "\"");
    }
    links.add(
        "<"
            + htmlUrl(request, listQuery)
            + ">; rel=\"alternate\"; type=\""
            + ContentNegotiator.HTML_MEDIA_TYPE
            + "\"");
    return links;
  }

  /**
   * The absolute format-specific URL of the requested collection: the tenant's base, the request
   * path (tenant prefix and suffix already stripped) and the format's suffix, plus the canonical
   * query string of a query collection's page when there is one (FR-EP-06, feature 042).
   */
  private String suffixUrl(HttpServletRequest request, RdfFormat format, String listQuery) {
    return tenant.base()
        + request.getRequestURI()
        + format.suffix()
        + (listQuery == null || listQuery.isEmpty() ? "" : "?" + listQuery);
  }

  /** The absolute {@code .html} URL of the requested collection. */
  private String htmlUrl(HttpServletRequest request, String listQuery) {
    return tenant.base()
        + request.getRequestURI()
        + ".html"
        + (listQuery == null || listQuery.isEmpty() ? "" : "?" + listQuery);
  }

  /**
   * Splits the resource URI into a {@link SpResource} (ADR 0031, decision 11), like a document
   * endpoint does: the namespace is the scheme and host, the local id is what follows the last
   * {@code /} of the path, query and fragment included, and the pad is the path in between, without
   * the last {@code /}. The resource type is {@code collection}, so the SPARQL side can tell a
   * collection's description query apart from a document's.
   */
  private SpResource toSpResource(
      String resourceUri,
      Map<String, String> pathVariables,
      String documentUri,
      String contextPath) {
    // Feature 087 follow-up of A5: a client path value that makes the filled resource URI
    // unparseable is refused as a client error (400 invalid-request); a misconfigured template
    // keeps the server-error mapping (ResourceUriTemplates.parseResourceUri).
    URI uri = ResourceUriTemplates.parseResourceUri(tenant, endpoint, pathVariables, resourceUri);
    ResourceUriTemplates.ResourceUriSplit split = ResourceUriTemplates.split(uri);
    // ADR 0115 residual, closed here: the document URI travels as the {@code document} variable
    // into the binding layer, so a client-controlled request target that makes it unparseable is
    // refused as a client error here (400), not as a 500 downstream; a misconfigured base, context
    // path or static path prefix keeps the server-error mapping (parseDocumentUri).
    ResourceUriTemplates.parseDocumentUri(tenant, endpoint, contextPath, documentUri);
    Map<String, String> variables = new LinkedHashMap<>(pathVariables);
    // FR-URI-12 (phase 2, ADR 0089): the describes mode travels with the resource, like on a
    // document endpoint, and the document's own URL as the variable {@code document} — the base
    // the shipped fragment query matches the fragments against.
    variables.put("describes", endpoint.describes() != null ? endpoint.describes() : "resource");
    variables.put("document", documentUri);
    return new SpResource(
        split.namespace(),
        split.pad(),
        split.localid(),
        "collection",
        variables,
        tenant.id() + ":" + endpoint.path());
  }
}
