package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.mapper.FramedJsonLdWriter;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.NotAcceptableException;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.jena.datatypes.xsd.XSDDatatype;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.vocabulary.DCAT;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.VOID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

/**
 * Serves the tenant's dataset description at {@code /.well-known/void} (FR-META-01), as the VoID
 * specification proposes: a {@code void:Dataset} and {@code dcat:Dataset} with the fixed facts from
 * the tenant configuration — title, description, publisher, licence (FR-META-02), the data version
 * and its release date as {@code pav:version} and {@code pav:createdOn} (feature 025), the URI
 * space and, when the tenant's default data source is a SPARQL endpoint, that endpoint as a {@code
 * dcat:DataService}, next to the tenant's configured event streams and dumps, each also a {@code
 * dcat:DataService} linked via {@code dcat:accessService} (FR-ES-01, feature 029, ADR 0023) — in
 * every negotiated format, HTML included (feature 005, ADR 0027). Derived statistics (VoID
 * partitions, triple counts) are a later feature; this description is built from configuration
 * alone, so it is served on every request without touching a data source.
 *
 * <p>The response is negotiated like a document's: format suffix, {@code _format}, then {@code
 * Accept}, with HTML as the default; every {@code 200} carries {@code Link} alternates for all
 * formats and a weak {@code ETag} over the serialised description and the configured data version,
 * so revalidation works and a new data version changes the tag.
 */
public class DatasetDescriptionHandler {

  /** The fixed path the dataset description is served at (FR-META-01). */
  public static final String PATH = "/.well-known/void";

  /** The PAV namespace, in which the data version and its release date are published. */
  private static final String PAV_NS = "http://purl.org/pav/";

  private static final String CACHE_CONTROL = "public, max-age=0, must-revalidate";

  private final TenantConfiguration tenant;
  private final ContentNegotiator negotiator = new ContentNegotiator();
  private final LanguageNegotiator languageNegotiator = new LanguageNegotiator();
  private final FramedJsonLdWriter framedJsonLd = new FramedJsonLdWriter();
  private final SpringTemplateEngine templateEngine;
  private final DatasetStatistics statistics;
  private final VocabularyLabels vocabularyLabels;
  private final CrossDomainExtractSnapshot crossDomainExtracts;

  public DatasetDescriptionHandler(
      TenantConfiguration tenant, SpringTemplateEngine templateEngine) {
    this(tenant, templateEngine, DatasetStatistics.none());
  }

  public DatasetDescriptionHandler(
      TenantConfiguration tenant,
      SpringTemplateEngine templateEngine,
      DatasetStatistics statistics) {
    this(tenant, templateEngine, statistics, CrossDomainExtractSnapshot.of(tenant.labelSources()));
  }

  /**
   * Constructor with the per-boot cross-domain extract snapshot shared by all of the tenant's
   * handlers (AC-2.5), so the extract bytes are read once per tenant per application start, not
   * once per handler.
   */
  public DatasetDescriptionHandler(
      TenantConfiguration tenant,
      SpringTemplateEngine templateEngine,
      DatasetStatistics statistics,
      CrossDomainExtractSnapshot crossDomainExtracts) {
    this.tenant = tenant;
    this.templateEngine = templateEngine;
    this.statistics = statistics;
    // FR-HTML-11 (feature 027): the tenant's vocabulary extracts, parsed once and cached.
    this.vocabularyLabels = VocabularyLabels.load(tenant.labelSources());
    // AC-2.5 (spec 094, ADR 0122, decision 9, as amended): the cross-domain extracts join this
    // page's entity tag through the shared per-boot snapshot.
    this.crossDomainExtracts = crossDomainExtracts;
  }

  /** Handles a request for {@code /.well-known/void} of this tenant. */
  public ResponseEntity<?> describe(HttpServletRequest request) {
    ContentNegotiator.Negotiation negotiation = negotiator.negotiate(request);
    if (negotiation.candidates().isEmpty() && !negotiation.html()) {
      throw new NotAcceptableException(
          "None of the offered formats (Turtle, JSON-LD also as plain application/json, N-Triples,"
              + " RDF/XML, RDF/JSON, HTML) is acceptable to the client",
          true);
    }
    String datasetUri = tenant.base() + PATH;
    Model model = datasetModel(tenant, datasetUri);
    // FR-HTML-15 / FR-META-01: the derived statistics (VoID partitions, triple count), cached per
    // boot, are part of the dataset description.
    statistics.addTo(model, datasetUri);
    String etag = weakTag(model);
    String ifNoneMatch = request.getHeader(HttpHeaders.IF_NONE_MATCH);
    org.springframework.http.MediaType etagMediaType =
        negotiation.html()
            ? ContentNegotiator.HTML_MEDIA_TYPE
            : negotiation.candidates().get(0).mediaType();
    if (ifNoneMatch != null && ifNoneMatch.contains(etag)) {
      return ResponseEntity.status(304)
          .header(HttpHeaders.ETAG, etag)
          .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
          .build();
    }
    if (negotiation.html()) {
      // FR-HTML-14 (feature 024): a value of one of the tenant's image properties renders as an
      // <img>. Feature 089 (ADR 0117, decision 2; AC-1.3): the page language is negotiated like on
      // any other HTML page instead of being hardcoded "nl" — ?lang=, then Accept-Language, then
      // the tenant's default. The label priority stays as it was (no label-selection change); the
      // language affects rendering only, never the ETag or the RDF answers.
      LanguageNegotiator.Selection language = languageNegotiator.negotiate(request, tenant);
      Map<String, Object> view =
          HtmlView.of(
              model,
              datasetUri,
              datasetUri,
              licenceOfTenant(),
              List.of(),
              language.language(),
              tenant.imageProperties(),
              tenant.imageUrlTemplate(),
              tenant.prefixes(),
              vocabularyLabels,
              // FR-HTML-06 (feature 031): the tenant's rendering rules style literal values.
              tenant.renderRules(),
              // FR-HTML-07 (feature 032): the tenant's map viewer link for geometry values.
              tenant.mapSettings().viewerUrlTemplate(),
              tenant.mapSettings().geometryPredicates(),
              // FR-URI-09 (feature 068, phase 3): the tenant's status predicates and successor
              // predicate feed the status banner of a withdrawn or ended resource here too; the
              // page renders byte-identical while the description carries no status triple.
              tenant.withdrawnStatus());
      // FR-HTML-04 (feature 017): subject IRI, alternate links and the description as JSON-LD.
      HtmlEmbed.enrich(view, model, request, datasetUri, tenant);
      // FR-HTML-17 (feature 021): Open Graph tags and the schema.org Dataset block translated
      // from the DCAT facts.
      HtmlEmbed.enrichFindability(view, model, request, datasetUri, tenant, "website");
      String html = templateEngine.process("description", new Context(Locale.ENGLISH, view));
      ResponseEntity.BodyBuilder response =
          ResponseEntity.ok()
              .contentType(ContentNegotiator.HTML_MEDIA_TYPE)
              .header(HttpHeaders.ETAG, etag)
              .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
              .header(HttpHeaders.LINK, alternateLinks(request).toArray(new String[0]))
              .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
              // script-src 'unsafe-inline' allows the embedded JSON-LD block (FR-HTML-04);
              // img-src allows the tenant's image hosts (FR-HTML-14, feature 024).
              .header("Content-Security-Policy", ContentSecurityPolicy.of(tenant))
              // ADR 0039: every HTML response carries Content-Language; a header-negotiated
              // language also carries Vary: Accept-Language.
              .header(HttpHeaders.CONTENT_LANGUAGE, language.language());
      if (language.byHeader()) {
        response.header(HttpHeaders.VARY, HttpHeaders.ACCEPT_LANGUAGE);
      }
      if (negotiation.byAccept()) {
        response
            .header(HttpHeaders.VARY, HttpHeaders.ACCEPT)
            .header(HttpHeaders.CONTENT_LOCATION, htmlUrl(request));
      }
      // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
      // among them the Content-Length of the GET body — and an empty body.
      return HeadContentLength.respond(response, request, html);
    }
    RdfFormat.Variant variant = chooseWritableFormat(negotiation, model);
    ResponseEntity.BodyBuilder response =
        ResponseEntity.ok()
            .contentType(variant.mediaType())
            .header(HttpHeaders.ETAG, etag)
            .header(HttpHeaders.CACHE_CONTROL, CACHE_CONTROL)
            .header(HttpHeaders.LINK, alternateLinks(request).toArray(new String[0]))
            .header(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
            .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Link, Location, Content-Location");
    if (negotiation.byAccept()) {
      response
          .header(HttpHeaders.VARY, HttpHeaders.ACCEPT)
          .header(HttpHeaders.CONTENT_LOCATION, suffixUrl(request, variant.format()));
    }
    // AC-3.10, FR-CN-09 (feature 039): HEAD answers with the same status and headers as GET —
    // among them the Content-Length of the GET body — and an empty body.
    if (variant.format() == RdfFormat.JSON_LD) {
      return HeadContentLength.respond(
          response,
          request,
          framedJsonLd.write(model, datasetUri, contextUri()).getBytes(StandardCharsets.UTF_8));
    }
    return HeadContentLength.respond(response, request, model, variant.mediaType());
  }

  /**
   * Builds the dataset description from the tenant's configuration: a {@code void:Dataset} and
   * {@code dcat:Dataset} at the well-known URI with the configured fixed facts, among them the data
   * version and its release date as {@code pav:version} and {@code pav:createdOn} (FR-META-01,
   * feature 025, ADR 0052).
   */
  static Model datasetModel(TenantConfiguration tenant, String datasetUri) {
    Model model = ModelFactory.createDefaultModel();
    model.setNsPrefix("void", VOID.getURI());
    model.setNsPrefix("dcat", DCAT.getURI());
    model.setNsPrefix("dct", DCTerms.getURI());
    TenantConfiguration.DatasetMetadata dataset = tenant.dataset();
    Resource subject = model.createResource(datasetUri);
    model.add(subject, RDF.type, VOID.Dataset);
    model.add(subject, RDF.type, DCAT.Dataset);
    if (dataset != null) {
      if (dataset.version() != null || dataset.releaseDate() != null) {
        // Only declared when used, so an unversioned tenant's description is byte for byte the
        // same as before feature 025.
        model.setNsPrefix("pav", PAV_NS);
      }
      if (dataset.title() != null) {
        model.add(subject, DCTerms.title, model.createLiteral(dataset.title()));
      }
      if (dataset.description() != null) {
        model.add(subject, DCTerms.description, model.createLiteral(dataset.description()));
      }
      if (dataset.publisher() != null) {
        model.add(subject, DCTerms.publisher, model.createResource(dataset.publisher().toString()));
      }
      if (dataset.licence() != null) {
        model.add(subject, DCTerms.license, model.createResource(dataset.licence().toString()));
      }
      if (dataset.version() != null) {
        // FR-META-01 (feature 025): the version of the data, as a plain literal.
        model.add(
            subject,
            model.createProperty(PAV_NS + "version"),
            model.createLiteral(dataset.version()));
      }
      if (dataset.releaseDate() != null) {
        // FR-META-01 (feature 025): the release date of the version, as an xsd:date literal.
        model.add(
            subject,
            model.createProperty(PAV_NS + "createdOn"),
            model.createTypedLiteral(dataset.releaseDate().toString(), XSDDatatype.XSDdate));
      }
      if (dataset.sparqlEndpoint() != null) {
        Resource service = model.createResource(tenant.base() + "/sparql");
        model.add(subject, DCAT.accessService, service);
        model.add(service, RDF.type, DCAT.DataService);
        model.add(service, DCTerms.title, model.createLiteral("SPARQL endpoint"));
        model.add(
            service, DCAT.endpointURL, model.createResource(dataset.sparqlEndpoint().toString()));
      }
      // FR-ES-01 / FR-META-01 (feature 029, ADR 0023): the configured event streams and dumps,
      // each a dcat:DataService linked from the dataset via dcat:accessService, alongside the
      // SPARQL endpoint service. ADR 0023 decision 1 lists a domain's streams as dcat:DataService
      // and says nothing about dumps as dcat:Distribution, so dumps are published the same way.
      // The service resource is the endpoint URL itself: SPieGeL serves no local URI for an
      // external stream or dump, and inventing one would break the link a client follows.
      for (TenantConfiguration.DatasetMetadata.AccessPoint accessPoint : dataset.accessPoints()) {
        if (accessPoint.endpointUrl() == null) {
          continue;
        }
        Resource service = model.createResource(accessPoint.endpointUrl().toString());
        model.add(subject, DCAT.accessService, service);
        model.add(service, RDF.type, DCAT.DataService);
        if (accessPoint.name() != null) {
          model.add(service, DCTerms.title, model.createLiteral(accessPoint.name()));
        }
        model.add(
            service, DCAT.endpointURL, model.createResource(accessPoint.endpointUrl().toString()));
        if (accessPoint.mediaType() != null) {
          model.add(service, DCAT.mediaType, model.createLiteral(accessPoint.mediaType()));
        }
      }
    }
    model.add(subject, VOID.uriSpace, model.createLiteral(tenant.base() + "/"));
    return model;
  }

  /** The tenant's licence IRI as a string (FR-META-02), or {@code null} when it configures none. */
  private String licenceOfTenant() {
    return tenant.dataset() != null && tenant.dataset().licence() != null
        ? tenant.dataset().licence().toString()
        : null;
  }

  /** The tenant's context URI for the framed JSON-LD variant, or {@code null}. */
  private String contextUri() {
    String path = tenant.jsonLdContext();
    if (path == null || path.isBlank()) {
      return null;
    }
    return tenant.base() + (path.startsWith("/") ? path : "/" + path);
  }

  /** Picks the first negotiated RDF variant the model can be written in. */
  private static RdfFormat.Variant chooseWritableFormat(
      ContentNegotiator.Negotiation negotiation, Model model) {
    for (RdfFormat.Variant candidate : negotiation.candidates()) {
      if (candidate.format().lang() != Lang.RDFXML || canBeWrittenAsRdfXml(model)) {
        return candidate;
      }
    }
    throw new NotAcceptableException(
        "The dataset description cannot be expressed in RDF/XML", negotiation.byAccept());
  }

  private static boolean canBeWrittenAsRdfXml(Model model) {
    try {
      RDFDataMgr.write(new ByteArrayOutputStream(), model, Lang.RDFXML);
      return true;
    } catch (RuntimeException exception) {
      return false;
    }
  }

  /**
   * A weak entity tag over the serialised description, the tenant and its configured data version,
   * like ADR 0020's tags. The version and the release date are hashed in explicitly, next to the
   * serialised description that already carries them as {@code pav:version} and {@code
   * pav:createdOn} (FR-META-01, feature 025): a new data version changes the tag even when every
   * other fact of the description stays the same, so caches revalidate exactly when the data
   * version moves.
   *
   * <p>AC-2.5 (spec 094, ADR 0122, decision 9, as amended; review correction: this handler's tag is
   * in scope for HTML): the cross-domain extract snapshot joins the digest for affected
   * configurations only, so a refresh at a new application start changes this page's tag and its
   * HTML revalidation follows. The tag is shared by every variant of the well-known URI, so it
   * conservatively changes for RDF validators too, while the RDF triples themselves carry no
   * extract enrichment (presentation only, ADR 0021, decision 8). A tenant without cross-domain
   * extracts keeps the exact legacy digest byte for byte (AC-3.1).
   */
  private String weakTag(Model model) {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    RDFDataMgr.write(buffer, model, Lang.TURTLE);
    StringBuilder input =
        new StringBuilder()
            .append(tenant.id())
            .append('\n')
            .append(configuredVersion())
            .append('\n')
            .append(configuredReleaseDate())
            .append('\n');
    if (!crossDomainExtracts.isEmpty()) {
      input.append(crossDomainExtracts.material()).append('\n');
    }
    input.append(buffer.toString(StandardCharsets.UTF_8));
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-1")
              .digest(input.toString().getBytes(StandardCharsets.UTF_8));
      return "W/\"" + HexFormat.of().formatHex(digest) + "\"";
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  /** The tenant's configured data version, or the empty string when it configures none. */
  private String configuredVersion() {
    TenantConfiguration.DatasetMetadata dataset = tenant.dataset();
    return dataset != null && dataset.version() != null ? dataset.version() : "";
  }

  /** The tenant's configured release date as an ISO string, or the empty string when absent. */
  private String configuredReleaseDate() {
    TenantConfiguration.DatasetMetadata dataset = tenant.dataset();
    return dataset != null && dataset.releaseDate() != null ? dataset.releaseDate().toString() : "";
  }

  /**
   * The {@code Link} header values with an {@code alternate} for each format of the well-known URI.
   */
  private List<String> alternateLinks(HttpServletRequest request) {
    List<String> links = new ArrayList<>();
    String licence = licenceOfTenant();
    if (licence != null) {
      // FR-META-02: the licence rides along in the Link header (see DocumentEndpointHandler).
      links.add("<" + licence + ">; rel=\"license\"");
    }
    for (RdfFormat format : RdfFormat.values()) {
      links.add(
          "<"
              + suffixUrl(request, format)
              + ">; rel=\"alternate\"; type=\""
              + format.mediaType()
              + "\"");
    }
    links.add(
        "<"
            + htmlUrl(request)
            + ">; rel=\"alternate\"; type=\""
            + ContentNegotiator.HTML_MEDIA_TYPE
            + "\"");
    return links;
  }

  private String suffixUrl(HttpServletRequest request, RdfFormat format) {
    return tenant.base() + request.getRequestURI() + format.suffix();
  }

  private String htmlUrl(HttpServletRequest request) {
    return tenant.base() + request.getRequestURI() + ".html";
  }
}
