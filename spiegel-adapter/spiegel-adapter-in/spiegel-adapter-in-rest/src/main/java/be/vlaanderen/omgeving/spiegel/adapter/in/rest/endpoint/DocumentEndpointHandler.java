package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.DataSourceBinding;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.FramedJsonLdWriter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.RdfGraphToJenaMapper;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.Skolemizer;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.metrics.MetricsRecorder;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.HtmlErrorPages;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.InvalidListParameterException;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.commons.rdf.api.Graph;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.sparql.vocabulary.FOAF;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.SKOS;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * One {@code document} endpoint: answers with the RDF description of the resource whose URI is the
 * endpoint's resource template filled in with the path variables (ADR 0031, decision 11). The
 * description is fetched through the {@link GetResourceUseCase} and enriched with the {@code
 * foaf:primaryTopic} and {@code foaf:page} links between the document and the resource (AC-2.5,
 * FR-URI-07). When the use case finds no resource, the {@code ResourceNotFoundException} propagates
 * and the advice turns it into a {@code 404} problem (AC-2.6).
 *
 * <p>Feature 004 part 1 adds the paged Hydra lists of ADR 0015 on the same document URIs, selected
 * by the reserved query parameters of {@link ListRequest}: {@code ?_property=co:element} for the
 * values of a property the tenant declares large (any other property is not a list and gets the
 * {@code 404} problem), {@code ?_inverse=imjv:stof} for the resources that refer to the resource
 * through one predicate, bare {@code ?_inverse} for the overview of incoming predicates with a
 * count each, and {@code &_page=N} for a further page. A list request is passed to the use case as
 * the profile {@code list} on an {@link SpResource} whose variables carry the keys {@code
 * property}, {@code inverse}, {@code collection}, {@code page} and {@code pageSize}; the SPARQL
 * side turns those into its list queries and returns the raw page graph (members with their labels,
 * ordered by IRI, plus the {@code hasMore} marker when it returned N+1 rows). This handler renders
 * that graph as the page with {@link HydraListPage}: a {@code hydra:Collection} at the list URI
 * with the {@code hydra:member} entries and a {@code hydra:PartialCollectionView} with {@code
 * hydra:first}, {@code hydra:previous} and {@code hydra:next} (no {@code next} on the last page).
 * The list's cache key profile string carries the list parameters, e.g. {@code
 * list:_property=co:element:_page=2}, because the {@link DescriptionCache.CacheKey} has fixed
 * fields; the profile passed to the use case stays plain {@code list}.
 *
 * <p>Feature 023 (FR-HTML-05) narrows {@code _inverse=…} to the predicates the tenant declares
 * inverse-able in {@code inverse-properties} (any other predicate gets the {@code 404} problem,
 * like a property that is not large) and adds the inverse-relations block to the HTML document
 * page: per declared predicate a bounded count of the referring resources and the link to its paged
 * list, read from the cached overview graph of the bare {@code ?_inverse} list.
 *
 * <p>Feature 024 (FR-HTML-14) renders a value of one of the tenant's image properties ({@code
 * image-properties}) as an {@code <img>} on the HTML page, written on the server: the {@code src}
 * is the image URI or a rendition URL built from the tenant's {@code image-url-template}, the alt
 * text comes from the image's label or description, and the image stays linked to its own URI. The
 * tenant's {@code image-hosts} are allowed in the page's Content-Security-Policy {@code img-src}
 * directive.
 *
 * <p>Feature 028 (FR-HTML-03) gives a kind of resource or a URI pattern its own page layout: the
 * tenant's layout rules ({@code layouts}) are evaluated in order against the description graph — a
 * rule's {@code type} against the {@code rdf:type}s of the root resource, a rule's {@code pattern}
 * against the resource URI — and the first matching rule's {@code template} renders the HTML page;
 * when no rule matches, the default {@code description} template renders it ({@link PageLayouts}).
 * List pages keep the default template.
 *
 * <p>Feature 030 (FR-HTML-05) adds the thesaurus hierarchy to the HTML document page of a {@code
 * skos:ConceptScheme} when the tenant enables it ({@code hierarchy}): the top concepts and their
 * narrower descendants up to the configured depth, bounded by the configured node count, each a
 * link labelled by its label. The hierarchy is fetched with one bounded SPARQL query on the
 * tenant's default data source at the public access level, policy-checked like any query, and
 * cached per boot per resource ({@link ThesaurusHierarchy}); without a data source, when disabled,
 * or when the query fails, the page is unchanged. RDF answers are not affected.
 *
 * <p>Feature 036 (FR-HTML-13, ADR 0019) adds the 'Also available as' section to the HTML document
 * page: the tenant's distribution rules ({@code distributions}) link the described resource to its
 * other distributions — its feature in an OGC API Features collection or WFS layer, a map viewer
 * centred on it. Every rule whose {@code type} matches an {@code rdf:type} of the resource or whose
 * {@code pattern} matches the resource URI applies, in configuration order ({@link
 * DistributionLinks}); the rule's {@code url-template} is filled with the resource URI at its
 * {@code {uri}} placeholder. A matching rule with a {@code media-type} also produces a {@code <link
 * rel="alternate">} in the page's head and a {@code Link} header with {@code rel="alternate"} on
 * the HTML response, so machines find the distribution too. List pages and RDF answers are not
 * affected.
 *
 * <p>Feature 041 (FR-HTML-05) adds the {@code _search} keyword parameter to the paged lists: {@code
 * ?_property=co:element&_search=benzeen} filters the members by their label (case-insensitive
 * CONTAINS, applied in the SPARQL list queries before paging). The keyword travels as the variable
 * {@code search} of the {@link SpResource}, is part of the list's canonical query string — so the
 * pagination links and the format alternates keep it — and of the cache key, so every keyword gets
 * its own cache entry and entity tag. The HTML list page renders a small search form (method GET,
 * input {@code _search}) with the list's own parameters as hidden fields. The bare {@code _inverse}
 * overview lists predicates, not labelled members, so it ignores the keyword.
 *
 * <p>A description links to its lists (ADR 0015, decision 5): when it holds values of a large
 * property, the document gets a {@code hydra:view} link to the list URI {@code
 * <doc>?_property=...}. The web adapter cannot expand the tenant's prefixes (they live in the
 * SPARQL-side configuration), so it recognises a large property in a description by the property's
 * local name at the end of the predicate IRI ({@code #local} or {@code /local}).
 *
 * <p>The response's format is negotiated here, not by Spring (story 3, FR-3): a format suffix, then
 * the {@code _format} parameter, then the {@code Accept} header weighed against SPieGeL's
 * preference order. A response negotiated by {@code Accept} carries {@code Vary: Accept} and {@code
 * Content-Location} (AC-3.7); a format-specific URL carries neither (AC-3.8). Every {@code 200}
 * carries a {@code Link} header with an {@code alternate} for each of the five formats (AC-3.9); on
 * a list request the alternates keep the list parameters, e.g. {@code
 * /doc/x.ttl?_property=co:element}. Feature 003 also accepts {@code application/json} (FR-CN-11):
 * the same framed JSON-LD document as {@code application/ld+json}, with the context in a {@code
 * Link} header of its own ({@code rel="http://www.w3.org/ns/json-ld#context"}, ADR 0017 decision
 * 6).
 *
 * <p>The JSON-LD variants are framed (ADR 0017, amended 2026-12-17): one {@code @context} and an
 * array {@code @graph} with the described resource as its first object, written by the {@link
 * FramedJsonLdWriter}. Feature 004 part 1 changes the context of a list (ADR 0015, decision 10):
 * when the rendered graph holds a {@code hydra:Collection}, the {@code @context} is the fixed Hydra
 * context SPieGeL publishes at the tenant's base plus {@code /context/hydra.jsonld}, not the
 * tenant's description context.
 *
 * <p>Every {@code 200} description or list also carries a weak {@code ETag} and {@code
 * Cache-Control: public, max-age=0, must-revalidate} (ADR 0020, NFR-OPS-03): the tag covers the
 * SPieGeL version, the tenant's configuration version, the per-boot data version and the variant
 * (media type and profile), so a client that revalidates gets {@code 304 Not Modified} after a
 * rollout. A matching {@code If-None-Match} is answered with {@code 304} before anything is queried
 * or serialised. Lists take part unchanged: their cache key — and thereby their tag — includes the
 * list parameters.
 *
 * <p>The description or list itself is served from the {@link DescriptionCache} (ADR 0020, decision
 * 1): the media type is not part of the cache key, so one cached graph serves every format of the
 * profile. The use case runs only on a cache miss.
 *
 * <p>Feature 085 (FR-URI-09, ADR 0113) refines the successor link of the status banner of feature
 * 068 (ADR 0096): where phase 3 mapped the successor URI with the serving endpoint's templates
 * only, the link now maps through the serving endpoint first and then through every other endpoint
 * of the tenant that carries a resource URI template, in configuration order ({@link
 * SuccessorDocumentUrlMapper}) — so a successor that lives under another endpoint's pattern or on
 * another host leads to that endpoint's document URL instead of keeping its raw URI. A successor
 * that no endpoint matches keeps its raw URI, the RDF answers and the ordinary property rows are
 * untouched, and a move's {@code 301} {@code Location} keeps the serving-endpoint-only mapping of
 * ADR 0038.
 *
 * <p>Emission B1 (design analysis "Emission order beyond query collections", §2.1, extending
 * feature 099, ADR 0127): when a verified data source opts in, the repository captures the emission
 * order of the paged lists of this endpoint too (the shipped list page queries emit one {@code
 * hydra:member} triple per member) and carries it in {@link ListPageGraph}. For a list request this
 * handler applies that order through the same intersection seam as the collection endpoint — the
 * captured IRIs intersected with the actual named members of the rendered page — to the HTML member
 * list and the framed JSON-LD member array. An absent or empty carrier, the over-ceiling rebuild
 * and the description path keep the previous output byte-identical; the capability stays opt-in per
 * data source with default {@code false}.
 */
public class DocumentEndpointHandler {

  /**
   * The profile of every list request (ADR 0015): the SPARQL side's query catalog answers it with
   * the list queries built from the {@link SpResource#variables() variables} {@code property},
   * {@code inverse}, {@code page} and {@code pageSize}.
   */
  private static final Profile LIST_PROFILE = new Profile("list");

  /**
   * The fixed JSON-LD context of lists, published by SPieGeL at the tenant's base plus this path
   * (ADR 0015, decision 10).
   */
  private static final String HYDRA_CONTEXT_PATH = "/context/hydra.jsonld";

  /** The access level of an unauthenticated request (FR-AC-01). */
  private static final String PUBLIC_ACCESS_LEVEL =
      AccessLevel.PUBLIC.name().toLowerCase(Locale.ROOT);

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
  private final ProfileNegotiator profileNegotiator = new ProfileNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final RdfGraphToJenaMapper mapper = new RdfGraphToJenaMapper();
  private final Skolemizer skolemizer;
  private final FramedJsonLdWriter framedJsonLd = new FramedJsonLdWriter();
  private final SpringTemplateEngine templateEngine;
  private final MetricsRecorder metrics;
  private final VocabularyLabels vocabularyLabels;
  private final ThesaurusHierarchy thesaurusHierarchy;
  private final SuccessorDocumentUrlMapper successorUrls;

  public DocumentEndpointHandler(
      TenantConfiguration tenant,
      EndpointConfiguration endpoint,
      GetResourceUseCase useCase,
      DescriptionCache descriptionCache,
      EntityTags entityTags,
      SpringTemplateEngine templateEngine,
      MetricsRecorder metrics,
      DataSourceBinding binding) {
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
    // Feature 030 (FR-HTML-05): the thesaurus hierarchy of concept scheme pages, on the tenant's
    // default data source; without a binding the section is never shown.
    this.thesaurusHierarchy = new ThesaurusHierarchy(tenant, binding, vocabularyLabels);
    // FR-URI-09 (feature 085, ADR 0113): the successor link of the status banner is mapped to the
    // successor's document URL by this endpoint first and then by every other endpoint of the
    // tenant that can map it, in configuration order (the cross-endpoint refinement ADR 0096
    // named); the candidate list is fixed per boot.
    this.successorUrls = SuccessorDocumentUrlMapper.of(tenant, endpoint);
  }

  /**
   * Handles a request that matched this endpoint's path template.
   *
   * @param pathVariables the variables of the endpoint's path template
   * @param request the incoming request, with the tenant's prefix and format suffix already
   *     stripped by the filter
   * @return the resource description or list page in the negotiated variant: a Jena {@link Model}
   *     for the plain RDF formats, the framed JSON-LD document as bytes for the JSON-LD variants
   */
  public ResponseEntity<?> describe(
      @PathVariable Map<String, String> pathVariables, HttpServletRequest request) {
    long start = System.nanoTime();
    ResponseEntity<?> response = doDescribe(pathVariables, request);
    // NFR-OPS-05: every answered description or list is timed, tagged by tenant, endpoint, format
    // and status.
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

  private ResponseEntity<?> doDescribe(
      Map<String, String> pathVariables, HttpServletRequest request) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD also as plain application/json, N-Triples,"
              + " RDF/XML, RDF/JSON) is acceptable to the client",
          true);
    }
    String resourceUri = ResourceUriResolver.resolve(tenant, endpoint, pathVariables, request);
    rejectFilterSortParameters(request);
    ListRequest list = ListRequest.of(request);
    String documentUri = tenant.base() + request.getRequestURI();
    if (list != null
        && list.property() != null
        && !tenant.largeProperties().contains(list.property())) {
      // ADR 0015, decision 4: only properties the tenant declares large are a list; any other
      // property is part of the description and gets the 404 problem, before any query.
      throw new ResourceNotFoundException(
          toSpResource(resourceUri, pathVariables, null, documentUri, request.getContextPath()));
    }
    if (list != null
        && list.inverse() != null
        && !list.inverse().isEmpty()
        && !tenant.inverseProperties().contains(list.inverse())) {
      // Feature 023 (FR-HTML-05): only predicates the tenant declares inverse-able are answered
      // as an inverse list; any other predicate gets the 404 problem, before any query.
      throw new ResourceNotFoundException(
          toSpResource(resourceUri, pathVariables, null, documentUri, request.getContextPath()));
    }
    SpResource spResource =
        toSpResource(resourceUri, pathVariables, list, documentUri, request.getContextPath());
    // FR-AC-01/02 (step 3): the caller's access level and UserContext come from the
    // AuthenticationFilter; the level is part of the cache key (NFR-SEC-03), so callers at
    // different
    // levels never share a cache entry or an entity tag.
    String accessLevel = accessLevelOf(request);
    UserContext userContext = userContextOf(request);
    // FR-CN-03 (step 7): the profile is negotiated per request — _profile, then Accept-Profile,
    // then the endpoint's default — and takes part in the cache key and the entity tag.
    ProfileNegotiator.Selection profileSelection = profileNegotiator.negotiate(request, endpoint);
    Profile profile = list != null ? LIST_PROFILE : new Profile(profileSelection.profile());
    DescriptionCache.CacheKey cacheKey =
        cacheKey(spResource, profileKey(list, profileSelection), accessLevel);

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
      // FR-URI-08: a recorded move answers 301 to the new URI, whose own document is reached from
      // the new id URI through the redirect endpoint (FR-URI-02).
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
    // Skolem IRI, in every format — the RDF serialisations and the HTML page rendered from the
    // same model alike.
    model = skolemizer.skolemize(model);
    if (model.contains(
        null,
        model.createProperty(GetResourceService.INCOMPLETE_PREDICATE),
        (org.apache.jena.rdf.model.RDFNode) null)) {
      // NFR-OPS-09: a description that reached the ceiling is counted per tenant.
      metrics.recordIncomplete(tenant.id());
    }
    String rootUri;
    // Emission B1 (design analysis §2.1, extending feature 099, ADR 0127): the captured emission
    // order of a document list page; empty for a description and for an absent or empty carrier.
    List<String> memberOrder = List.of();
    if (list != null) {
      // ADR 0015: the list URI is the document URI plus the list parameters; the page is rendered
      // as a hydra:Collection at that URI.
      String collectionUri = list.uri(documentUri);
      HydraListPage.render(model, collectionUri, list, documentUri);
      // The same intersection seam the collection handler uses: the captured order intersected
      // with the actual named members of this page, so entries absent from the page and blank
      // nodes never leak into the rendering and an absent or empty carrier preserves the existing
      // output. The over-ceiling rebuild drops the whole carrier before this point.
      memberOrder =
          CollectionEndpointHandler.memberOrderOf(graph, hydraMembersOf(model, collectionUri));
      rootUri = collectionUri;
    } else {
      model.add(
          model.createResource(documentUri), FOAF.primaryTopic, model.createResource(resourceUri));
      model.add(model.createResource(resourceUri), FOAF.page, model.createResource(documentUri));
      addListViewLinks(model, documentUri);
      rootUri = resourceUri;
    }

    String listQueryForHtml = list != null ? list.query() : null;
    if (negotiation.html()) {
      // Feature 005 (ADR 0027): HTML is one more format of the same description, rendered on the
      // server from the same cached graph. Feature 023 (FR-HTML-05): a document page also shows
      // the resource's inverse relations, each with a bounded count and the link to its paged
      // list.
      List<Map<String, Object>> inverseRelations = List.of();
      if (list == null && !tenant.inverseProperties().isEmpty()) {
        inverseRelations = inverseRelationsOf(spResource, documentUri, accessLevel, userContext);
      }
      return htmlResponse(
          request,
          model,
          rootUri,
          documentUri,
          cacheKey,
          negotiation,
          listQueryForHtml,
          list,
          profileSelection,
          accessLevel,
          inverseRelations,
          memberOrder);
    }
    RdfFormat.Variant variant = chooseWritableFormat(negotiation, model);
    String contextUri = HydraListPage.isListPage(model) ? hydraContextUri() : contextUri();
    String listQuery = list != null ? list.query() : null;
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
    // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    if (variant.format() == RdfFormat.JSON_LD) {
      // ADR 0017, amended 2026-12-17: the JSON-LD variants are framed, with the tenant's context;
      // ADR 0015, decision 10: a list uses the fixed Hydra context instead. Emission B1: a list
      // page passes the captured member order; a description passes the empty list, which retains
      // the three-argument output byte-for-byte.
      return HeadContentLength.respond(
          response,
          request,
          framedJsonLd
              .write(model, rootUri, contextUri, memberOrder)
              .getBytes(StandardCharsets.UTF_8));
    }
    return HeadContentLength.respond(response, request, model, variant.mediaType());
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
   * The fixed context URI of a list (ADR 0015, decision 10): the tenant's base plus {@code
   * /context/hydra.jsonld}, published by SPieGeL itself.
   */
  private String hydraContextUri() {
    return tenant.base() + HYDRA_CONTEXT_PATH;
  }

  /**
   * Adds the {@code hydra:view} links from the document to its lists (ADR 0015, decision 5): for
   * every large property the tenant declares whose values the description holds, one triple {@code
   * <doc> hydra:view <doc?_property=...>}.
   */
  private void addListViewLinks(Model model, String documentUri) {
    Property view = model.createProperty(HydraListPage.NS, "view");
    Resource document = model.createResource(documentUri);
    for (String largeProperty : tenant.largeProperties()) {
      String localName = localNameOf(largeProperty);
      if (localName != null && hasPredicateWithLocalName(model, localName)) {
        model.add(
            document,
            view,
            model.createResource(
                new ListRequest(largeProperty, null, 1, null, null, Map.of()).uri(documentUri)));
      }
    }
  }

  /** The local part of a prefixed name, or {@code null} when it has no {@code :}. */
  private static String localNameOf(String prefixedName) {
    int colon = prefixedName.indexOf(':');
    return colon >= 0 && colon < prefixedName.length() - 1
        ? prefixedName.substring(colon + 1)
        : null;
  }

  /**
   * Whether the model has a predicate whose IRI ends at {@code #local} or {@code /local}. The web
   * adapter cannot expand the tenant's prefixes, so it recognises a large property in a description
   * by its local name at the end of the predicate IRI.
   */
  private static boolean hasPredicateWithLocalName(Model model, String localName) {
    for (Statement statement : model.listStatements().toList()) {
      String predicate = statement.getPredicate().getURI();
      if (predicate != null
          && (predicate.endsWith("#" + localName) || predicate.endsWith("/" + localName))) {
        return true;
      }
    }
    return false;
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
   * The cache key of the description or list (ADR 0020, amended 2026-12-17): tenant, endpoint, the
   * resource's namespace/pad/localid, profile and access level. The endpoint key is the resource's
   * {@code configid}, {@code tenantId:path}.
   *
   * <p>For a list the profile field carries the list parameters, e.g. {@code
   * list:_property=co:element:_page=2}: the {@link DescriptionCache.CacheKey} has fixed fields, so
   * the parameters go into the profile string, which keeps every page and every list in its own
   * cache entry and its own entity tag.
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
    Model tombstone = org.apache.jena.rdf.model.ModelFactory.createDefaultModel();
    org.apache.jena.rdf.model.Resource subject = tombstone.createResource(resourceUri);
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
   * The {@code Cache-Control} of a description: public responses may be revalidated; a non-public
   * level's response is {@code private} (NFR-SEC-03) and tells crawlers not to index it
   * (FR-HTML-16, {@code X-Robots-Tag}).
   */
  private static String cacheControlOf(String accessLevel) {
    return PUBLIC_ACCESS_LEVEL.equals(accessLevel)
        ? CACHE_CONTROL
        : "private, max-age=0, must-revalidate";
  }

  /**
   * Refuses the reserved {@code _filter.*} and {@code _sort} parameters on a document endpoint
   * (AC-4.3, extended from the collection endpoints in feature 087): a document endpoint configures
   * no {@code filter-sort} group, so the strict namespace answers 400 before any query runs instead
   * of silently dropping a filter that would mislead the client about what the list contains. The
   * machine answer is the existing {@code invalid-request} problem; an HTML client gets the
   * friendly error page through the {@link InvalidListParameterException} subtype (feature 098).
   */
  private static void rejectFilterSortParameters(HttpServletRequest request) {
    if (request.getParameter("_sort") != null) {
      throw new InvalidListParameterException(
          InvalidListParameterException.Reason.NOT_CONFIGURED,
          "The _sort parameter requires a query collection with a filter-sort configuration");
    }
    java.util.Enumeration<String> parameterNames = request.getParameterNames();
    while (parameterNames.hasMoreElements()) {
      String name = parameterNames.nextElement();
      if (name.startsWith(ListRequest.FILTER_PREFIX)) {
        throw new InvalidListParameterException(
            InvalidListParameterException.Reason.NOT_CONFIGURED,
            "The "
                + name
                + " parameter requires a query collection with a filter-sort configuration");
      }
    }
  }

  /**
   * The profile string of the cache key: {@code default} for a description; for a list the profile
   * name {@code list} followed by the list parameters, so that the key — and with it the entity tag
   * — differs per property, inverse and page. The profile passed to the use case itself stays plain
   * {@code list}.
   */
  private static String profileKey(ListRequest list, ProfileNegotiator.Selection profileSelection) {
    if (list == null) {
      return profileSelection.profile();
    }
    return listProfileKey(list);
  }

  /**
   * The profile string of the cache key of a list: the profile name {@code list} followed by the
   * list parameters, so that the key — and with it the entity tag — differs per property, inverse
   * and page. The profile passed to the use case itself stays plain {@code list}.
   */
  private static String listProfileKey(ListRequest list) {
    StringBuilder key = new StringBuilder(LIST_PROFILE.name());
    if (list.property() != null) {
      key.append(":_property=").append(list.property());
    }
    if (list.inverse() != null) {
      key.append(list.inverse().isEmpty() ? ":_inverse" : ":_inverse=" + list.inverse());
    }
    if (list.search() != null) {
      // Feature 041: the keyword is part of the cache key, so every search gets its own cache
      // entry and its own entity tag.
      key.append(":_search=").append(list.search());
    }
    return key.append(":_page=").append(list.page()).toString();
  }

  /**
   * The inverse-relations block of an HTML document page (FR-HTML-05, feature 023): for every
   * predicate the tenant declares inverse-able, the bounded count of the resources that refer to
   * the described resource through it and the link to its paged list. The counts come from the raw
   * overview graph of the bare {@code _inverse} list (ADR 0015, decisions 3 and 8), fetched through
   * the use case with the profile {@code list} and cached under the same key as a bare {@code
   * ?_inverse} request, so the block and the overview page share one cache entry. A resource
   * without incoming relations yields an empty graph, which the repository reports as not found;
   * that means a count of zero here, not a 404.
   */
  private List<Map<String, Object>> inverseRelationsOf(
      SpResource spResource, String documentUri, String accessLevel, UserContext userContext) {
    ListRequest overview = new ListRequest(null, "", 1, null, null, Map.of());
    Map<String, String> variables = new LinkedHashMap<>(spResource.variables());
    variables.put("collection", overview.uri(documentUri));
    variables.put("page", String.valueOf(overview.page()));
    variables.put("pageSize", String.valueOf(tenant.pageSize()));
    SpResource overviewResource =
        new SpResource(
            spResource.namespace(),
            spResource.pad(),
            spResource.localid(),
            spResource.resourceType(),
            variables,
            spResource.configid());
    Graph graph;
    try {
      graph =
          cachedGraph(
              cacheKey(overviewResource, listProfileKey(overview), accessLevel),
              overviewResource,
              LIST_PROFILE,
              userContext);
    } catch (ResourceNotFoundException noIncomingRelations) {
      graph = null;
    }
    return InverseRelations.of(
        graph != null ? mapper.toJenaModel(graph) : null,
        documentUri,
        tenant.inverseProperties(),
        tenant.prefixes());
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
   * Renders the description or list page as HTML (feature 005, ADR 0027): the same graph, the same
   * cache entry, the same entity tag per variant; the {@code .html} suffix URL as {@code
   * Content-Location} when negotiated by {@code Accept}.
   */
  private ResponseEntity<?> htmlResponse(
      HttpServletRequest request,
      Model model,
      String rootUri,
      String documentUri,
      DescriptionCache.CacheKey cacheKey,
      ContentNegotiator.Negotiation negotiation,
      String listQuery,
      ListRequest list,
      ProfileNegotiator.Selection profileSelection,
      String accessLevel,
      List<Map<String, Object>> inverseRelations,
      List<String> memberOrder) {
    // FR-HTML-12 (step 7a): the page language comes from ?lang=, then Accept-Language, then the
    // tenant's default; it affects rendering only, never the cache key.
    LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
    // Feature 028 (FR-HTML-03): the tenant's layout rules give a kind of resource or a URI
    // pattern its own page layout — the first matching rule selects the template; a list page
    // keeps the default template. The selection happens BEFORE the view is built, because it
    // feeds the one page-eligibility decision for the interactive map island of feature 053
    // (ADR 0081, decisions 1 and 4, and the 2026-12-24 amendment, decision 3).
    //
    // 2026-12-25 product decision (allow-list, fail-closed; ADR 0081 amendment of 2026-12-25):
    // ONLY the ordinary document template {@link PageLayouts#DEFAULT_TEMPLATE} may build the map
    // model, render the island and receive the island-only Content-Security-Policy hosts. List
    // pages, the shipped compact layout of ADR 0055, every other shipped template and every
    // tenant-supplied custom template get no map model and no island CSP — unknown and custom
    // templates fail closed to no-island. A future explicit capability contract may add templates
    // later; it is deliberately not built now. Those denied pages keep the map model null, so
    // their policy and body stay byte-identical to a page without a supported geometry. HtmlView
    // additionally enforces the non-list invariant itself, so no caller can produce an island on
    // a list page.
    String template =
        HydraListPage.isListPage(model)
            ? PageLayouts.DEFAULT_TEMPLATE
            : PageLayouts.selectTemplate(tenant.layouts(), model, rootUri, tenant.prefixes());
    boolean mapIslandEligible = list == null && PageLayouts.DEFAULT_TEMPLATE.equals(template);
    Map<String, Object> view =
        HtmlView.of(
            model,
            rootUri,
            documentUri,
            LicenceResolver.licenceOf(request),
            tenant.languages(),
            language.language(),
            tenant.imageProperties(),
            tenant.imageUrlTemplate(),
            tenant.prefixes(),
            vocabularyLabels,
            // FR-HTML-06 (feature 031): the tenant's rendering rules style literal values.
            tenant.renderRules(),
            // FR-HTML-07 (feature 032) and FR-HTML-06 (feature 053, phase 1): the tenant's map
            // viewer link for geometry values and the interactive map island when enabled.
            tenant.mapSettings(),
            // FR-URI-09 (feature 060, phase 2): the tenant's status predicates and successor
            // predicate feed the status banner of a withdrawn or ended resource.
            tenant.withdrawnStatus(),
            // FR-URI-09 (feature 068, phase 3; cross-endpoint since feature 085, ADR 0113): the
            // successor link points at the successor's document URL, mapped with this endpoint's
            // URI and path templates like a move's Location (FR-URI-08, ADR 0038), then with the
            // other endpoints of the tenant in configuration order.
            this::successorDocumentUrl,
            // ADR 0081, decisions 1 and 4, and the 2026-12-24 amendment, decision 3, with the
            // 2026-12-25 allow-list product decision: the island pre-pass runs only when this one
            // eligibility decision admits it (a non-list page rendered with the ordinary document
            // template) — and HtmlView additionally enforces the non-list invariant itself.
            mapIslandEligible);
    // Feature 023 (FR-HTML-05): the inverse-relations block of a document page.
    view.put("inverseRelations", inverseRelations);
    // Feature 041 (FR-HTML-05): the search form of a list page — the current keyword in the
    // input, the list's own parameters as hidden fields, so a submitted search keeps the list
    // and starts at its first page (no _page field).
    if (list != null) {
      view.put("searchKeyword", list.search());
      view.put("listProperty", list.property());
      view.put("listInverse", list.inverse());
      view.put("listSearchable", list.isSearchable());
    }
    // Emission B1 (design analysis §2.1, extending feature 099, ADR 0127): a document list page
    // applies the captured order to the members list HtmlView built — a stable rank sort that
    // gives the listed members their captured prefix ranks and leaves every unlisted member in
    // its existing relative order. An empty order (a description, an absent or empty carrier, the
    // over-ceiling rebuild) leaves the view untouched, so the fallback stays byte-identical.
    if (list != null && !memberOrder.isEmpty() && view.get("members") != null) {
      view.put("members", applyMemberOrder(view.get("members"), memberOrder));
    }
    // Feature 030 (FR-HTML-05): the thesaurus hierarchy block of a concept scheme page.
    view.put("hierarchy", hierarchyOf(model, rootUri, listQuery));
    // Feature 036 (FR-HTML-13): the distribution links of a document page — every matching rule
    // applies, in configuration order; a match with a media type also feeds the head's alternate
    // links and the Link header, so machines find the other distributions of the same thing too
    // (ADR 0019). List pages carry no distribution links.
    List<Map<String, Object>> distributions =
        listQuery == null
            ? DistributionLinks.matching(tenant.distributions(), model, rootUri, tenant.prefixes())
            : List.of();
    view.put("distributions", distributions);
    // Feature 061 (FR-URI-12, phase 2, ADR 0089): a document that describes its hash URIs too
    // lists every fragment in the description with its label, each linking to its own URI — the
    // anchor in the same document. Any other mode, a list page and a description without
    // fragments give an empty list, so those pages are unchanged. Feature 068 (phase 3): each
    // withdrawn term also carries its status and successor with it. Feature 072 (FR-HTML-12,
    // phase 2): the per-term banner's texts follow the same negotiated page language as the rest
    // of the page.
    view.put(
        "fragments",
        list == null ? fragmentsOf(model, rootUri, documentUri, language.language()) : List.of());
    List<Map<String, String>> distributionAlternates = new ArrayList<>();
    List<String> distributionLinkHeaders = new ArrayList<>();
    for (Map<String, Object> distribution : distributions) {
      if (distribution.get("mediaType") != null) {
        Map<String, String> alternate = new LinkedHashMap<>();
        alternate.put("type", (String) distribution.get("mediaType"));
        alternate.put("href", (String) distribution.get("url"));
        distributionAlternates.add(alternate);
        distributionLinkHeaders.add(
            "<"
                + distribution.get("url")
                + ">; rel=\"alternate\"; type=\""
                + distribution.get("mediaType")
                + "\"");
      }
    }
    // FR-HTML-04 (feature 017): the page carries its data — subject IRI, alternate links, JSON-LD.
    HtmlEmbed.enrich(view, model, request, rootUri, tenant, distributionAlternates);
    // FR-HTML-17 (feature 021): Open Graph tags and a separate schema.org block; a page about one
    // resource is an article, a list page a website.
    HtmlEmbed.enrichFindability(
        view, model, request, rootUri, tenant, listQuery == null ? "article" : "website");
    // Feature 028 (FR-HTML-03): the template was selected before the view was built, together
    // with the island-eligibility decision it feeds (see above).
    String html = templateEngine.process(template, new Context(Locale.ENGLISH, view));
    // Feature 036 (FR-HTML-13): the Link header of the HTML response also carries an alternate
    // per matching distribution rule with a media type.
    List<String> htmlLinkHeaders =
        new ArrayList<>(linkHeaders(request, null, contextUri(), listQuery));
    htmlLinkHeaders.addAll(distributionLinkHeaders);
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
            .header(
                HttpHeaders.ETAG, entityTags.weakTag(cacheKey, ContentNegotiator.HTML_MEDIA_TYPE))
            .header(HttpHeaders.CACHE_CONTROL, cacheControlOf(accessLevel))
            .header(ProfileNegotiator.CONTENT_PROFILE_HEADER, profileSelection.profile())
            .header(HttpHeaders.LINK, htmlLinkHeaders.toArray(new String[0]))
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
            .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Link, Location, Content-Location")
            // script-src 'unsafe-inline' allows the embedded JSON-LD block (FR-HTML-04);
            // img-src allows the tenant's image hosts (FR-HTML-14, feature 024); a page that
            // carries the interactive map island of feature 053 also allows the pinned library
            // host in script-src, the tile host in img-src and — since the 2026-12-24
            // marker-stylesheet/CSP amendment — the pinned stylesheet host in style-src and
            // img-src (the marker images resolve relative to the CSS URL), only on that page.
            // The island keys are non-null exactly when the one eligibility decision above
            // admitted the island pre-pass and it found a supported geometry, so a page that
            // renders no island — no geometry, a degraded geometry, a disabled tenant, a list
            // page, or any template other than the ordinary document template (the 2026-12-25
            // allow-list decision: compact, other shipped and custom templates fail closed) —
            // keeps its policy byte-identical.
            .header(
                "Content-Security-Policy",
                ContentSecurityPolicy.of(tenant, view.get("mapGeoJson") != null))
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
    // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    return HeadContentLength.respond(response, request, html);
  }

  /**
   * The members of a rendered list page: the objects of its {@code hydra:member} triples at the
   * collection URI (emission B1) — the actual page members the captured order is intersected with,
   * the same seam input as the collection handler's {@code hydraMembersOf}.
   */
  private static List<Resource> hydraMembersOf(Model model, String collectionUri) {
    Resource collection = model.createResource(collectionUri);
    List<Resource> members = new ArrayList<>();
    for (Statement statement :
        model
            .listStatements(
                collection,
                model.createProperty(HydraListPage.NS, "member"),
                (org.apache.jena.rdf.model.RDFNode) null)
            .toList()) {
      if (statement.getObject().isResource()) {
        members.add(statement.getObject().asResource());
      }
    }
    return members;
  }

  /**
   * Applies the captured emission order to the members list of a list-page view (emission B1): a
   * stable rank sort that gives the listed members their captured prefix ranks and leaves every
   * unlisted member in its existing relative order — the same contract as the collection handler's
   * HTML list, without introducing a new baseline sort, so the fallback output stays byte-identical
   * whenever the order is empty. The view's {@code members} is the {@code List<Map<String,
   * String>>} that {@link HtmlView#of} builds for a list page.
   */
  @SuppressWarnings("unchecked")
  private static List<Map<String, String>> applyMemberOrder(
      Object members, List<String> memberOrder) {
    List<Map<String, String>> ordered = new ArrayList<>((List<Map<String, String>>) members);
    Map<String, Integer> ranks = new LinkedHashMap<>();
    for (int index = 0; index < memberOrder.size(); index++) {
      ranks.putIfAbsent(memberOrder.get(index), index);
    }
    ordered.sort(
        Comparator.comparingInt(entry -> ranks.getOrDefault(entry.get("uri"), Integer.MAX_VALUE)));
    return ordered;
  }

  /**
   * The document URL of a successor (FR-URI-09, feature 068, phase 3, ADR 0096; cross-endpoint
   * since feature 085, ADR 0113): the successor URI mapped with this endpoint's resource and path
   * templates first — the same mapping a move's {@code Location} uses (FR-URI-08, ADR 0038) — and,
   * when it matches none, with every other endpoint of the tenant that carries a resource template,
   * in configuration order. A successor that no endpoint matches keeps its own URI, exactly like a
   * move's new URI does.
   */
  private String successorDocumentUrl(String successorUri) {
    return successorUrls.documentUrlOf(successorUri);
  }

  /**
   * The fragments block of an HTML document page (FR-URI-12, phase 2, ADR 0089): every subject of
   * the description whose URI starts with the document URI plus {@code #} — the hash URIs the
   * document describes together with itself — except the described resource itself, each with its
   * label by the tenant's language priority and a link to its own URI (the anchor in the same
   * document). Only in the {@code document-and-fragments} mode; any other mode gives an empty list,
   * so the page is unchanged. The server never receives the fragment, so this list is the only
   * place a single term is addressed — no per-fragment 404, 301 or 410 is ever attempted
   * (FR-URI-09).
   *
   * <p>Feature 068 (FR-URI-09, phase 3, ADR 0096): a withdrawn term also carries its own {@code
   * statusBanner} — its status values and, when a successor triple is present, the link to its
   * successor (mapped to the successor's document URL like the document-level banner) — so the
   * term's status shows with the term, not only in the document-level description. The banner is
   * {@code null} when the term carries no status triple, in which case the template renders nothing
   * extra and the page stays byte-identical.
   *
   * <p>Feature 072 (FR-HTML-12, phase 2, ADR 0100): {@code pageLang} is the negotiated page
   * language of the request; the per-term banner's interface texts (the boolean yes/no inside a
   * literal status and the status and successor labels) resolve from it, exactly like the
   * document-level banner of {@link HtmlView#of}.
   */
  private List<Map<String, Object>> fragmentsOf(
      Model model, String rootUri, String documentUri, String pageLang) {
    if (!EndpointConfiguration.DESCRIBES_DOCUMENT_AND_FRAGMENTS.equals(endpoint.describes())) {
      return List.of();
    }
    String prefix = documentUri + "#";
    InterfaceTexts texts = InterfaceTexts.of(pageLang);
    List<Map<String, Object>> fragments = new ArrayList<>();
    for (Resource subject : model.listSubjects().toList()) {
      if (!subject.isURIResource() || subject.getURI().equals(rootUri)) {
        continue;
      }
      if (subject.getURI().startsWith(prefix)) {
        Map<String, Object> fragment = new LinkedHashMap<>();
        fragment.put("uri", subject.getURI());
        fragment.put(
            "label",
            HtmlView.labelOf(
                model, subject, tenant.languages(), vocabularyLabels, tenant.prefixes()));
        fragment.put(
            "statusBanner",
            HtmlView.statusBanner(
                model,
                subject,
                tenant.languages(),
                vocabularyLabels,
                tenant.prefixes(),
                tenant.renderRules(),
                tenant.withdrawnStatus(),
                this::successorDocumentUrl,
                texts));
        fragments.add(fragment);
      }
    }
    fragments.sort(Comparator.comparing(fragment -> (String) fragment.get("uri")));
    return fragments;
  }

  /**
   * The thesaurus hierarchy block of an HTML document page (FR-HTML-05, feature 030): the top
   * concepts of the described resource and their narrower descendants as a nested list of links,
   * when the tenant enables the hierarchy, the request is not a list and the described resource is
   * a {@code skos:ConceptScheme}; otherwise an empty list, and the page is unchanged. The tree is
   * fetched and cached by {@link ThesaurusHierarchy}; RDF answers never carry it.
   */
  private List<Map<String, Object>> hierarchyOf(Model model, String rootUri, String listQuery) {
    if (listQuery != null || !tenant.hierarchy().enabled()) {
      return List.of();
    }
    Resource root = model.createResource(rootUri);
    if (!model.contains(root, RDF.type, SKOS.ConceptScheme)) {
      return List.of();
    }
    return thesaurusHierarchy.treeOf(rootUri);
  }

  /** The absolute {@code .html} URL of the requested document or list. */
  private String htmlUrl(HttpServletRequest request, String listQuery) {
    return tenant.base()
        + request.getRequestURI()
        + ".html"
        + (listQuery == null || listQuery.isEmpty() ? "" : "?" + listQuery);
  }

  /**
   * The {@code Link} header values: an {@code alternate} for each of the five formats (AC-3.9), and
   * for the plain JSON variant of JSON-LD also the context, as JSON-LD 1.1 allows for a document
   * served as {@code application/json} (ADR 0017, decision 6). Plain JSON is not an alternate of
   * its own: {@code .jsonld} stays the bookmarkable URL of the JSON-LD document. On a list request
   * the alternates keep the list parameters.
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
   * The absolute format-specific URL of the requested document or list: the tenant's base, the
   * request path (tenant prefix and suffix already stripped), the format's suffix and, on a list
   * request, the list's query parameters, e.g. {@code /doc/x.ttl?_property=co:element}.
   */
  private String suffixUrl(HttpServletRequest request, RdfFormat format, String listQuery) {
    return tenant.base()
        + request.getRequestURI()
        + format.suffix()
        + (listQuery == null || listQuery.isEmpty() ? "" : "?" + listQuery);
  }

  /**
   * Splits the resource URI into a {@link SpResource} (ADR 0031, decision 11): the namespace is the
   * scheme and host, the local id is what follows the last {@code /} of the path, query and
   * fragment included, and the pad is the path in between, without the last {@code /}. A list
   * request adds the variables of the SPARQL-side contract (ADR 0015, decision 3): {@code property}
   * and {@code inverse} carry the prefixed names expanded to full IRIs with the tenant's prefix map
   * (FR-SPARQL-03), {@code collection} carries the list URI, {@code page} and {@code pageSize}
   * carry the paging window, and {@code search} carries the {@code _search} keyword of feature 041,
   * next to the path variables.
   */
  private SpResource toSpResource(
      String resourceUri,
      Map<String, String> pathVariables,
      ListRequest list,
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
    // FR-URI-12 (phase 2, ADR 0089): the describes mode travels with the resource, so the SPARQL
    // side can add the fragment queries of a document that describes its hash URIs too, and the
    // document's own public URL travels as the variable {@code document} — the base the shipped
    // fragment query matches the fragments against (open question 47) and a value a tenant's own
    // configured query may use next to {@code ?resource}.
    variables.put("describes", endpoint.describes() != null ? endpoint.describes() : "resource");
    variables.put("document", documentUri);
    if (list != null) {
      if (list.property() != null) {
        variables.put("property", expand(tenant, list.property()));
      }
      if (list.inverse() != null && !list.inverse().isEmpty()) {
        variables.put("inverse", expand(tenant, list.inverse()));
      }
      variables.put("collection", list.uri(documentUri));
      variables.put("page", String.valueOf(list.page()));
      variables.put("pageSize", String.valueOf(tenant.pageSize()));
      if (list.search() != null && list.isSearchable()) {
        // Feature 041 (FR-HTML-05): the keyword travels as the variable {@code search}; the
        // SPARQL side binds it as a plain literal, so the parameterized substitution escapes it
        // and it cannot inject query syntax. The bare _inverse overview lists predicates, not
        // labelled members, so the keyword is not passed for it.
        variables.put("search", list.search());
      }
    }
    return new SpResource(
        split.namespace(),
        split.pad(),
        split.localid(),
        "document",
        variables,
        tenant.id() + ":" + endpoint.path());
  }

  /**
   * Expands a prefixed name ({@code co:element}) to a full IRI with the tenant's prefix map
   * (FR-SPARQL-03).
   *
   * @throws InvalidRequestException when the prefix is not configured
   */
  private static String expand(TenantConfiguration tenant, String prefixedName) {
    int colon = prefixedName.indexOf(':');
    String prefix = colon > 0 ? prefixedName.substring(0, colon) : null;
    String namespace = prefix != null ? tenant.prefixes().get(prefix) : null;
    if (namespace == null) {
      throw new InvalidRequestException("Unknown prefix in '" + prefixedName + "'");
    }
    return namespace + prefixedName.substring(colon + 1);
  }
}
