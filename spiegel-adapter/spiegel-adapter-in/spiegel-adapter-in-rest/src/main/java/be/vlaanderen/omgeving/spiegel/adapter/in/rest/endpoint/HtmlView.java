package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.Property;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdf.model.Statement;
import org.apache.jena.vocabulary.DCTerms;
import org.apache.jena.vocabulary.RDF;
import org.apache.jena.vocabulary.RDFS;
import org.apache.jena.vocabulary.SKOS;

/**
 * Builds the Thymeleaf model of a description page (feature 005, ADR 0027): the resource's title
 * (its label in the tenant's language priority, then its type), its types, its properties as rows —
 * literals as text, IRIs as links when they live on the same host, blank nodes nested one level —
 * and the links to its paged lists. Everything is escaped by Thymeleaf ({@code th:} text).
 *
 * <p>Feature 024 (FR-HTML-14): a value whose predicate is one of the tenant's image properties is a
 * picture — the row carries an {@code image} (the rendition URL) and an {@code alt} next to the
 * {@code link} to the image's own URI, and the template renders an {@code <img>} written on the
 * server, so the image shows without JavaScript.
 *
 * <p>Feature 027 (FR-HTML-11, ADR 0021): the label of an IRI is resolved in order — the label
 * present in the description graph (today's behaviour), then the tenant's configured {@link
 * VocabularyLabels} (reviewed extracts of external vocabularies), then a prefixed name when the
 * tenant's prefix map knows the namespace, else the full IRI. Property and object labels both
 * benefit; vocabularies are never fetched from the web.
 *
 * <p>Feature 031 (FR-HTML-06): a literal value is rendered by the tenant's data-dependent rendering
 * rules ({@link DataDrivenRendering}) — the first rule whose datatype or predicate matches selects
 * the renderer, then the shipped defaults (dates as {@code yyyy-MM-dd}, booleans as {@code
 * yes}/{@code no}); when no rule matches, the lexical form is shown, as before.
 *
 * <p>Feature 032 (FR-HTML-07, phase 1): a literal value that is a geometry — its predicate is one
 * of the tenant's configured geometry predicates, or its datatype is the GeoSPARQL {@code
 * wktLiteral} — carries a {@code map} next to its {@code text}: the URL of the tenant's map viewer,
 * built on the server from the configured URL template ({@code {uri}} = the subject URI, {@code
 * {wkt}} = the URL-encoded lexical form of the literal). The template renders a 'View on map' link
 * written on the server, so the map shows without JavaScript; without a configured template no link
 * is added and the page renders exactly as before.
 *
 * <p>Feature 053 (FR-HTML-06, phase 1): when the tenant enables the interactive map, the HTML
 * document page of a resource that carries a geometry value shows an interactive map island next to
 * the map viewer link of feature 032. The island's geometry is embedded in the page as GeoJSON
 * derived from the WKT literal ({@link WktGeoJson}: {@code POINT}, {@code LINESTRING}, {@code
 * POLYGON} and the {@code MULTI*} forms since phase 2 (feature 058), with the CRS interpreted —
 * WGS84 passes finite coordinates through (a number that overflows to a non-finite double
 * degrades), Belgian Lambert 1972 is converted, any other CRS or unsupported form degrades to the
 * link only), and the map renders with a browser library loaded from the tenant's pinned,
 * configurable URL. The page stays fully readable without JavaScript (NFR-UI-04): the geometry text
 * and the link remain — the island is an addition, not a replacement.
 *
 * <p>Feature 091 (FR-HTML-07, second half, ADR 0119): the island pre-pass also recognises the
 * CRS-tagged coordinate-pair form of {@link CoordinatePairGeoJson} — a mandatory GeoSPARQL-style
 * CRS prefix {@code <IRI>} followed by exactly two whitespace-separated numbers — when the WKT
 * grammar does not parse the value. WGS84 pairs pass finite coordinates through verbatim, Belgian
 * Lambert 1972 pairs are converted, and a bare pair, an unsupported CRS, a malformed pair or a
 * non-finite number degrades to the map viewer link only, never a wrong map; recognition stays
 * gated by {@code isGeometry} and the row pass, the map-link construction and the template are
 * untouched.
 *
 * <p>Feature 053 amendment (2026-12-24, marker-stylesheet/CSP phase): the island page also loads
 * the library's stylesheet from the tenant's pinned, configurable {@code stylesheetUrl} — a {@code
 * <link rel="stylesheet">} in the head, rendered only when the page carries the island — because
 * the stylesheet positions the tiles and the markers and Leaflet resolves its marker images
 * relative to the CSS URL. The page-level key {@code mapStylesheetUrl} carries the URL and is
 * {@code null} when the page carries no island, so every other page renders exactly as before.
 *
 * <p>Feature 036 (FR-HTML-13): the 'Also available as' section holds the matches of the tenant's
 * distribution rules ({@link DistributionLinks}); the document handler puts them in the view, this
 * class only declares the key empty so every template can rely on it.
 *
 * <p>Feature 037 (FR-RA-05): a value whose predicate is {@code owl:unionOf} or {@code
 * owl:intersectionOf} and whose object is an RDF list of named classes renders as a readable,
 * comma-separated list of member links — each member shown by its label, resolved like any other
 * value — instead of the raw {@code rdf:first}/{@code rdf:rest} blank-node nesting. Every other
 * blank-node structure keeps the nested rendering, and the RDF answers are unchanged: this is HTML
 * rendering only.
 *
 * <p>Feature 041 (FR-HTML-05): a list page carries the keys of its search form — {@code
 * searchKeyword}, {@code listProperty}, {@code listInverse} and {@code listSearchable} — declared
 * here empty so every template can rely on them; the document handler fills them from the {@code
 * ListRequest} when the page is a searchable list.
 *
 * <p>Feature 060 (FR-URI-09, phase 2, ADR 0088): when the description carries a triple whose
 * predicate is one of the tenant's status predicates ({@code owl:deprecated}, {@code adms:status},
 * {@code prov:invalidatedAtTime} by default), the page carries a {@code statusBanner} — the status
 * values and, when a successor triple ({@code dct:isReplacedBy} by default) is present, the link to
 * the successor — which the template shows at the top of the HTML document page. The banner is
 * {@code null} when no status triple is present, so a page without one renders byte-identical to
 * before feature 060; the RDF answers keep the status and successor triples from the store
 * untouched, and the triples keep their ordinary rows (an addition, not a replacement).
 *
 * <p>Feature 068 (FR-URI-09, phase 3, ADR 0096): the withdrawn-status settings are wired into the
 * views that kept {@link TenantConfiguration.WithdrawnStatus#EMPTY} in phase 2 — the compact layout
 * (ADR 0055), the dataset description and the SPARQL result pages — and the successor link is
 * mapped to the successor's document URL with the serving endpoint's URI and path templates, the
 * same mapping a move's {@code Location} uses (FR-URI-08, ADR 0038): the full overload takes an
 * optional {@code successorDocumentUrl} mapper ({@code null} keeps the raw successor URI, and a
 * successor that matches no template keeps it too, like a move's {@code Location}). The same banner
 * computation is shared per subject through {@link #statusBanner}, so a hash-URI document that
 * describes all its fragments (FR-URI-12 phase 2, feature 061) shows each withdrawn term's status
 * and successor with the term.
 *
 * <p>Feature 072 (FR-HTML-12, phase 2, ADR 0100): the interface texts of the page — the {@code
 * boolean} renderer's yes/no and the status and successor labels of the status banner — follow the
 * negotiated page language {@code pageLang} through {@link InterfaceTexts}, resolved from the
 * module-local resource bundles. The base bundle holds the words the pages showed before feature
 * 072, so a page whose negotiated language has no bundle renders byte-identical to before; the
 * banner model carries the resolved labels as {@code statusLabel} and {@code successorLabel} for
 * the templates.
 *
 * <p>Feature 074 (FR-HTML-12, interface texts phase 2, ADR 0102): the remaining fixed labels of the
 * description templates — {@code Type:}, {@code View on map}, {@code Collection}, {@code Search
 * this list:}, {@code Search}, {@code Lists}, {@code Incoming relations}, {@code Hierarchy}, {@code
 * Also available as}, {@code Fragments} and {@code Licence:} — follow the same page language. The
 * full {@code of} overload resolves them once per page and carries them on the view as the {@code
 * texts} map ({@code typeLabel}, {@code viewOnMapLabel}, {@code collectionLabel}, {@code
 * listSearchLabel}, {@code searchLabel}, {@code listsLabel}, {@code inverseRelationsLabel}, {@code
 * hierarchyLabel}, {@code distributionsLabel}, {@code fragmentsLabel}, {@code licenceLabel}), which
 * the templates render through {@code th:block} — stripped without a trace, so the base-bundle
 * words keep every existing page byte-identical while its language resolves to the base bundle.
 * Every overload chains to the full one, so every handler that renders a description template
 * resolves the same bundles as any other page. The short overloads that default {@code pageLang} to
 * {@code "nl"} remain for compatibility; since feature 089 (ADR 0117, decision 2) the dataset
 * description and the SPARQL result pages negotiate their page language instead of hardcoding
 * {@code "nl"}.
 *
 * <p>Feature 078 (FR-HTML-12, ADR 0106): a bundle for the default language ships — {@code
 * interface-texts_nl.properties} — because the product owner decided that Dutch pages render Dutch
 * instead of the base bundle's English words on purpose. Every page negotiated in {@code nl} now
 * renders the Dutch words; a page in a language without its own bundle still renders the base
 * bundle's words, byte-identical to before. No signature and no fallback rule changed.
 */
public final class HtmlView {

  private HtmlView() {}

  /** The GeoSPARQL datatype whose literal values are geometries whatever their predicate. */
  private static final String WKT_LITERAL_DATATYPE =
      "http://www.opengis.net/ont/geosparql#wktLiteral";

  /** The OWL namespace of the class-expression predicates (FR-RA-05, feature 037). */
  private static final String OWL_NS = "http://www.w3.org/2002/07/owl#";

  /**
   * The predicates whose object is a class expression rendered as a readable member list (FR-RA-05,
   * feature 037): {@code owl:unionOf} and {@code owl:intersectionOf}.
   */
  private static final Set<String> CLASS_EXPRESSION_PREDICATES =
      Set.of(OWL_NS + "unionOf", OWL_NS + "intersectionOf");

  /** The label properties, in priority order (FR-HTML-10/12). */
  private static final List<Property> LABEL_PROPERTIES =
      List.of(RDFS.label, SKOS.prefLabel, DCTerms.title);

  /** The description properties, in priority order, for the alt text of an image (FR-HTML-14). */
  private static final List<Property> DESCRIPTION_PROPERTIES =
      List.of(DCTerms.description, RDFS.comment);

  /** The template model of the description or list page of {@code rootUri}. */
  public static Map<String, Object> of(Model model, String rootUri, String documentUri) {
    return of(model, rootUri, documentUri, null, List.of(), "nl");
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's
   * licence (FR-META-02) shown in the footer when configured.
   */
  public static Map<String, Object> of(
      Model model, String rootUri, String documentUri, String licence) {
    return of(model, rootUri, documentUri, licence, List.of(), "nl");
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's
   * licence (FR-META-02) in the footer and the page language (FR-HTML-12): labels are chosen by the
   * tenant's language priority {@code languages}, and the page carries {@code pageLang}.
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang) {
    return of(model, rootUri, documentUri, licence, languages, pageLang, List.of(), null, Map.of());
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's image
   * settings (FR-HTML-14, feature 024) next to the licence and the page language: {@code
   * imageProperties} are the image properties as prefixed names, expanded with the tenant's {@code
   * prefixes} map, and {@code imageUrlTemplate} the rendition URL template with its {@code {uri}}
   * placeholder ({@code null} when the image URI itself is the {@code src}).
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes) {
    return of(
        model,
        rootUri,
        documentUri,
        licence,
        languages,
        pageLang,
        imageProperties,
        imageUrlTemplate,
        prefixes,
        VocabularyLabels.empty());
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's label
   * sources (FR-HTML-11, feature 027) next to the image settings: {@code vocabularyLabels} holds
   * the reviewed extracts of external vocabularies, consulted for a label after the description
   * graph and before the fallback of a prefixed name (when {@code prefixes} knows the namespace) or
   * the full IRI.
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes,
      VocabularyLabels vocabularyLabels) {
    return of(
        model,
        rootUri,
        documentUri,
        licence,
        languages,
        pageLang,
        imageProperties,
        imageUrlTemplate,
        prefixes,
        vocabularyLabels,
        TenantConfiguration.RenderRules.EMPTY);
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's
   * data-dependent rendering rules (FR-HTML-06, feature 031) next to the label sources: {@code
   * renderRules} select how a literal value is rendered — the first matching rule wins, then the
   * shipped defaults; when no rule matches, the literal's lexical form is shown, as before.
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes,
      VocabularyLabels vocabularyLabels,
      TenantConfiguration.RenderRules renderRules) {
    return of(
        model,
        rootUri,
        documentUri,
        licence,
        languages,
        pageLang,
        imageProperties,
        imageUrlTemplate,
        prefixes,
        vocabularyLabels,
        renderRules,
        null,
        List.of());
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's map
   * settings (FR-HTML-07, feature 032, phase 1) next to the rendering rules: {@code
   * mapViewerUrlTemplate} is the URL template of the tenant's map viewer, with its {@code {uri}}
   * placeholder replaced by the subject URI and its {@code {wkt}} placeholder by the URL-encoded
   * lexical form of the geometry literal ({@code null} when the tenant configures none, in which
   * case no map link is added), and {@code geometryPredicates} the predicates whose literal values
   * count as geometries, as prefixed names expanded with the tenant's {@code prefixes} map. A
   * literal also counts as a geometry when its datatype is the GeoSPARQL {@code wktLiteral},
   * whatever its predicate.
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes,
      VocabularyLabels vocabularyLabels,
      TenantConfiguration.RenderRules renderRules,
      String mapViewerUrlTemplate,
      List<String> geometryPredicates) {
    // Feature 053: the interactive map stays disabled on this overload; the document handler passes
    // the tenant's full map settings to the overload below. Feature 068 (phase 3): the status
    // banner stays disabled on this overload too — WithdrawnStatus.EMPTY — exactly as in phase 2;
    // the dataset description and the SPARQL result pages pass the tenant's settings to the
    // overload below.
    return of(
        model,
        rootUri,
        documentUri,
        licence,
        languages,
        pageLang,
        imageProperties,
        imageUrlTemplate,
        prefixes,
        vocabularyLabels,
        renderRules,
        mapViewerUrlTemplate,
        geometryPredicates,
        TenantConfiguration.WithdrawnStatus.EMPTY);
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's
   * withdrawn-status settings (FR-URI-09, feature 068, phase 3, ADR 0096) next to the map viewer
   * link settings: like the overload above — the interactive map stays disabled — but the status
   * banner of a withdrawn or ended resource is computed from {@code withdrawnStatus} instead of
   * staying disabled. The dataset description and the SPARQL result pages wire the tenant's
   * settings through this overload since phase 3; a page without a status triple renders
   * byte-identical to before, and no successor-URL mapping is applied here (these pages have no
   * document endpoint whose URI and path templates could map it, so the successor link stays its
   * own URI, like a successor that matches no template).
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes,
      VocabularyLabels vocabularyLabels,
      TenantConfiguration.RenderRules renderRules,
      String mapViewerUrlTemplate,
      List<String> geometryPredicates,
      TenantConfiguration.WithdrawnStatus withdrawnStatus) {
    return of(
        model,
        rootUri,
        documentUri,
        licence,
        languages,
        pageLang,
        imageProperties,
        imageUrlTemplate,
        prefixes,
        vocabularyLabels,
        renderRules,
        new TenantConfiguration.MapSettings(
            mapViewerUrlTemplate, geometryPredicates, null, null, false, null),
        withdrawnStatus,
        null);
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's full
   * map settings (FR-HTML-07, feature 032, phase 1; FR-HTML-06, feature 053, phase 1; FR-HTML-07,
   * feature 058, phase 2; FR-HTML-07, feature 091, second half) next to the rendering rules: the
   * map viewer link of feature 032 for every geometry value, and — when the tenant enables the
   * interactive map — the map island of feature 053 on the first geometry value whose WKT (feature
   * 058) or CRS-tagged coordinate pair (feature 091, ADR 0119) parses to a supported form in a
   * supported CRS. The island's page-level keys {@code mapGeoJson} (the geometry embedded as a
   * GeoJSON feature collection), {@code mapLibraryUrl} (the pinned library URL), {@code mapTileUrl}
   * (the tile URL template) and {@code mapStylesheetUrl} (the pinned stylesheet URL, since the
   * 2026-12-24 marker-stylesheet/CSP amendment) are {@code null} when the page carries no island,
   * so the page renders exactly as before.
   *
   * <p>Feature 060 (FR-URI-09, phase 2): the status banner stays disabled on this overload — {@link
   * TenantConfiguration.WithdrawnStatus#EMPTY} — so a caller that does not wire the feature renders
   * exactly as before; the document handler passes the tenant's full withdrawn-status settings to
   * the overload below, and the dataset description and the SPARQL result pages have wired them
   * since feature 068 (phase 3) through the map-viewer-link overload above.
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes,
      VocabularyLabels vocabularyLabels,
      TenantConfiguration.RenderRules renderRules,
      TenantConfiguration.MapSettings mapSettings) {
    return of(
        model,
        rootUri,
        documentUri,
        licence,
        languages,
        pageLang,
        imageProperties,
        imageUrlTemplate,
        prefixes,
        vocabularyLabels,
        renderRules,
        mapSettings,
        TenantConfiguration.WithdrawnStatus.EMPTY);
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the tenant's
   * withdrawn-status settings (FR-URI-09, feature 060, phase 2, ADR 0088) next to the map settings:
   * when the description carries a triple whose predicate is one of the tenant's status predicates,
   * the page carries a {@code statusBanner} — the status values and, when a successor triple is
   * present, the link to the successor — shown at the top of the HTML document page. The banner is
   * {@code null} when no status triple is present, in which case the page renders byte-identical to
   * before feature 060; the RDF answers are never affected, and the status and successor triples
   * keep their ordinary rows on the page (an addition, not a replacement). The successor link is
   * the successor's own URI; the document handler has mapped it to the successor's document URL
   * since feature 068 (phase 3) through the overload below.
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes,
      VocabularyLabels vocabularyLabels,
      TenantConfiguration.RenderRules renderRules,
      TenantConfiguration.MapSettings mapSettings,
      TenantConfiguration.WithdrawnStatus withdrawnStatus) {
    return of(
        model,
        rootUri,
        documentUri,
        licence,
        languages,
        pageLang,
        imageProperties,
        imageUrlTemplate,
        prefixes,
        vocabularyLabels,
        renderRules,
        mapSettings,
        withdrawnStatus,
        null);
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the successor-URL
   * mapping of feature 068 (FR-URI-09, phase 3, ADR 0096) next to the withdrawn-status settings:
   * {@code successorDocumentUrl} maps the successor's URI to its document URL — the serving
   * endpoint's URI and path templates, the same mapping a move's {@code Location} uses (FR-URI-08,
   * ADR 0038). A {@code null} mapper keeps the raw successor URI, and so does a successor that
   * matches no template (the mapper returns the URI itself, or {@code null}, in which case the raw
   * URI is kept). Every other behaviour is as on the overload above.
   *
   * <p>This overload keeps the interactive map island eligible, exactly as before the page-
   * eligibility decision of ADR 0081 (decisions 1 and 4, and the 2026-12-24 amendment, decision 3)
   * was made explicit: it delegates to the overload below with {@code mapIslandEligible} {@code
   * true}, so every existing caller renders exactly as before. The non-list invariant of the
   * overload below applies to this overload too: a list page never carries an island, whatever the
   * eligibility. The document endpoint calls the overload below with the eligibility it decides
   * after layout selection.
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes,
      VocabularyLabels vocabularyLabels,
      TenantConfiguration.RenderRules renderRules,
      TenantConfiguration.MapSettings mapSettings,
      TenantConfiguration.WithdrawnStatus withdrawnStatus,
      Function<String, String> successorDocumentUrl) {
    return of(
        model,
        rootUri,
        documentUri,
        licence,
        languages,
        pageLang,
        imageProperties,
        imageUrlTemplate,
        prefixes,
        vocabularyLabels,
        renderRules,
        mapSettings,
        withdrawnStatus,
        successorDocumentUrl,
        true);
  }

  /**
   * The template model of the description or list page of {@code rootUri}, with the page-
   * eligibility decision for the interactive map island of feature 053 next to the successor-URL
   * mapping: when {@code mapIslandEligible} is {@code false}, the island pre-pass is skipped and
   * the page-level map keys ({@code mapGeoJson}, {@code mapLibraryUrl}, {@code mapTileUrl}, {@code
   * mapStylesheetUrl}) stay {@code null}, so the page gains no island and no island-only
   * Content-Security-Policy host (ADR 0081, decisions 1 and 4, and the 2026-12-24 amendment,
   * decision 3). Approved reading (product decision, 2026-12-25, ADR 0081 amendment of 2026-12-25):
   * ONLY the ordinary document template ({@link PageLayouts#DEFAULT_TEMPLATE}) is eligible — the
   * document endpoint passes {@code false} for list pages, the shipped compact layout, every other
   * shipped template and every tenant-supplied custom template, which fail closed to no-island; a
   * future explicit capability contract may add templates later and is deliberately not built now.
   * Independently of the eligibility, the pre-pass never runs on a list page ({@link
   * HydraListPage#isListPage}): the non-list invariant is enforced here so that no caller can
   * produce an island on a list page whose collection root carries a supported geometry. Every
   * other behaviour is as on the overload above.
   */
  public static Map<String, Object> of(
      Model model,
      String rootUri,
      String documentUri,
      String licence,
      List<String> languages,
      String pageLang,
      List<String> imageProperties,
      String imageUrlTemplate,
      Map<String, String> prefixes,
      VocabularyLabels vocabularyLabels,
      TenantConfiguration.RenderRules renderRules,
      TenantConfiguration.MapSettings mapSettings,
      TenantConfiguration.WithdrawnStatus withdrawnStatus,
      Function<String, String> successorDocumentUrl,
      boolean mapIslandEligible) {
    TenantConfiguration.MapSettings maps =
        mapSettings == null ? TenantConfiguration.MapSettings.EMPTY : mapSettings;
    TenantConfiguration.WithdrawnStatus withdrawn =
        withdrawnStatus == null ? TenantConfiguration.WithdrawnStatus.EMPTY : withdrawnStatus;
    Map<String, Object> view = new LinkedHashMap<>();
    view.put("resourceUri", rootUri);
    view.put("documentUri", documentUri);
    view.put("licence", licence);
    view.put("pageLang", pageLang);
    // Feature 072 (FR-HTML-12, phase 2, ADR 0100): the interface texts of the page follow the
    // negotiated page language, resolved from the module-local resource bundles. The base bundle
    // holds the current words, so a page in a language without a bundle renders byte-identical to
    // before feature 072; since feature 078 (ADR 0106) the default language nl has its own bundle
    // and renders Dutch on purpose.
    InterfaceTexts texts = InterfaceTexts.of(pageLang);
    // Feature 074 (FR-HTML-12, interface texts phase 2, ADR 0102): the remaining fixed labels of
    // the description templates — the block titles and field labels — are interface texts of the
    // page language too. They are resolved here once per page and carried on the view as one map,
    // so every handler that renders a description template through this view (the document
    // endpoint, the dataset description and the SPARQL result pages) serves them in the page's
    // language; the base bundle holds the current words, so those pages render byte-identical
    // while their language resolves to it (since feature 078, ADR 0106, that is every language
    // except nl, which has its own bundle). Every key is always present: SpEL map access fails on
    // absent keys.
    Map<String, String> textLabels = new LinkedHashMap<>();
    textLabels.put("typeLabel", texts.text(InterfaceTexts.TYPE_LABEL));
    textLabels.put("viewOnMapLabel", texts.text(InterfaceTexts.VIEW_ON_MAP_LABEL));
    textLabels.put("collectionLabel", texts.text(InterfaceTexts.COLLECTION_LABEL));
    textLabels.put("listSearchLabel", texts.text(InterfaceTexts.LIST_SEARCH_LABEL));
    textLabels.put("searchLabel", texts.text(InterfaceTexts.SEARCH_LABEL));
    textLabels.put("listsLabel", texts.text(InterfaceTexts.LISTS_LABEL));
    textLabels.put("inverseRelationsLabel", texts.text(InterfaceTexts.INVERSE_RELATIONS_LABEL));
    textLabels.put("hierarchyLabel", texts.text(InterfaceTexts.HIERARCHY_LABEL));
    textLabels.put("distributionsLabel", texts.text(InterfaceTexts.DISTRIBUTIONS_LABEL));
    textLabels.put("fragmentsLabel", texts.text(InterfaceTexts.FRAGMENTS_LABEL));
    textLabels.put("licenceLabel", texts.text(InterfaceTexts.LICENCE_LABEL));
    // Feature 089 (ADR 0117, decision 4): the accessibility structure texts — the skip link, the
    // property-table caption and the accessible names of the navigation landmarks — are interface
    // texts of the page language too, carried on the same texts map.
    textLabels.put("skipToContentLabel", texts.text(InterfaceTexts.SKIP_TO_CONTENT_LABEL));
    textLabels.put("propertiesCaption", texts.text(InterfaceTexts.PROPERTIES_CAPTION));
    textLabels.put("navListsLabel", texts.text(InterfaceTexts.NAV_LISTS_LABEL));
    textLabels.put(
        "navInverseRelationsLabel", texts.text(InterfaceTexts.NAV_INVERSE_RELATIONS_LABEL));
    textLabels.put("navDistributionsLabel", texts.text(InterfaceTexts.NAV_DISTRIBUTIONS_LABEL));
    textLabels.put("navFragmentsLabel", texts.text(InterfaceTexts.NAV_FRAGMENTS_LABEL));
    view.put("texts", textLabels);
    List<String> priority = languages == null ? List.of() : languages;
    Resource root = model.createResource(rootUri);
    view.put("title", labelOf(model, root, priority, vocabularyLabels, prefixes));
    view.put("types", typeLabels(model, root, priority, vocabularyLabels, prefixes));
    Set<String> geometryIris = geometryIris(maps.geometryPredicates(), prefixes);
    // Feature 053 (FR-HTML-06, phase 1): the interactive map island hangs on the first geometry
    // value of the described resource whose WKT parses to a supported form; a resource without such
    // a value gets no island, and the page renders exactly as before. Feature 091 (FR-HTML-07,
    // second half, ADR 0119): when the WKT grammar does not parse the value, the CRS-tagged
    // coordinate-pair form is tried next — the first geometry value that parses, WKT or pair,
    // becomes the map target; a bare or invalid pair returns null too, so the value keeps its map
    // viewer link only, never a wrong map. ADR 0081 (decisions 1 and 4, and the 2026-12-24
    // amendment, decision 3), with the 2026-12-25 allow-list product decision: the pre-pass runs
    // only when the caller admits the island (mapIslandEligible — the document endpoint decides
    // that after layout selection, admitting only the ordinary document template) AND the page is
    // not a list page. The non-list invariant is enforced here, in the view itself, so no caller —
    // including the legacy overloads that keep the island eligible — can produce an island, a
    // GeoJSON block or an island-only CSP host on a list page whose collection root carries a
    // supported geometry.
    Statement mapTarget = null;
    String mapGeoJson = null;
    if (maps.interactiveEnabled() && mapIslandEligible && !HydraListPage.isListPage(model)) {
      for (Statement statement : model.listStatements(root, null, (RDFNode) null).toList()) {
        if (statement.getObject().isLiteral() && isGeometry(statement, geometryIris)) {
          String lexicalForm = statement.getObject().asLiteral().getString();
          String geometry = WktGeoJson.toGeoJson(lexicalForm);
          if (geometry == null) {
            geometry = CoordinatePairGeoJson.toGeoJson(lexicalForm);
          }
          if (geometry != null) {
            mapTarget = statement;
            mapGeoJson = featureCollection(rootUri, geometry);
            break;
          }
        }
      }
    }
    view.put(
        "rows",
        propertyRows(
            model,
            root,
            priority,
            imageIris(imageProperties, prefixes),
            imageUrlTemplate,
            vocabularyLabels,
            prefixes,
            renderRules,
            maps,
            geometryIris,
            mapTarget,
            mapGeoJson,
            texts));
    // Feature 060 (FR-URI-09, phase 2): the status banner of a withdrawn or ended resource — the
    // values of the tenant's status predicates and the link to its successor; null when the
    // description carries no status triple, in which case the page renders byte-identical to
    // before feature 060. Feature 068 (phase 3): the successor link is mapped to the successor's
    // document URL when a mapper is given.
    view.put(
        "statusBanner",
        statusBanner(
            model,
            root,
            priority,
            vocabularyLabels,
            prefixes,
            renderRules,
            withdrawn,
            successorDocumentUrl,
            texts));
    view.put("listLinks", listLinks(model, documentUri));
    // Feature 061 (FR-URI-12, phase 2, ADR 0089): the fragments block; the document handler
    // overrides this with the hash URIs of the page when the endpoint describes its document
    // together with all its fragments.
    view.put("fragments", List.of());
    // Feature 023 (FR-HTML-05): the inverse-relations block; the document handler overrides this
    // with the block of the page when the tenant declares inverse-able predicates.
    view.put("inverseRelations", List.of());
    // Feature 030 (FR-HTML-05): the thesaurus hierarchy block; the document handler overrides this
    // with the tree of the page when the tenant enables it and the resource is a concept scheme.
    view.put("hierarchy", List.of());
    // Feature 036 (FR-HTML-13): the distribution links; the document handler overrides this with
    // the matches of the tenant's distribution rules when the page describes a single resource.
    view.put("distributions", List.of());
    // Feature 041 (FR-HTML-05): the list search form; the document handler overrides these with
    // the list request's keyword and parameters when the page is a searchable list.
    view.put("searchKeyword", null);
    view.put("listProperty", null);
    view.put("listInverse", null);
    view.put("listSearchable", false);
    view.put("isList", HydraListPage.isListPage(model));
    if (HydraListPage.isListPage(model)) {
      view.put("members", memberLabels(model, root, priority, vocabularyLabels, prefixes));
    }
    // Feature 053: the island's page-level keys, null when the page carries no island.
    view.put("mapGeoJson", mapGeoJson);
    view.put("mapLibraryUrl", mapGeoJson != null ? maps.libraryUrl() : null);
    view.put(
        "mapTileUrl",
        mapGeoJson != null && maps.tileHost() != null
            ? maps.tileHost() + "/{z}/{x}/{y}.png"
            : null);
    // Feature 053 amendment (2026-12-24, marker-stylesheet/CSP phase): the island page loads the
    // library's stylesheet from the tenant's pinned URL — the link in the head and the stylesheet
    // host in the page's style-src and img-src (Leaflet resolves its marker images relative to the
    // CSS URL); null when the page carries no island, so every other page renders exactly as
    // before.
    view.put("mapStylesheetUrl", mapGeoJson != null ? maps.stylesheetUrl() : null);
    return view;
  }

  /** The resource's label: rdfs:label, then skos:prefLabel, then dct:title, then its URI. */
  private static String labelOf(Model model, Resource resource) {
    return labelOf(model, resource, List.of());
  }

  /**
   * The resource's label by the tenant's language priority (FR-HTML-10/12): among the {@code
   * rdfs:label}, {@code skos:prefLabel} and {@code dct:title} literals, the one whose language tag
   * comes first in {@code priority} wins; a label without language tag comes after all prioritised
   * ones; any other label after that; without any label, the URI. Shared with the collection
   * endpoint's page (feature 022).
   */
  static String labelOf(Model model, Resource resource, List<String> priority) {
    return labelOf(model, resource, priority, VocabularyLabels.empty(), Map.of());
  }

  /**
   * The resource's label by the tenant's language priority, with the label sources of FR-HTML-11
   * (feature 027): the label present in the description graph wins, then the label of the
   * configured vocabulary extracts, then a prefixed name when the tenant's prefix map knows the
   * namespace, else the full IRI. A blank node without a label has no IRI to fall back to.
   */
  static String labelOf(
      Model model,
      Resource resource,
      List<String> priority,
      VocabularyLabels vocabularyLabels,
      Map<String, String> prefixes) {
    String label = bestLiteral(model, resource, priority, LABEL_PROPERTIES);
    if (label != null) {
      return label;
    }
    String uri = resource.getURI();
    if (uri == null) {
      return null;
    }
    String vocabularyLabel = vocabularyLabels.label(uri, priority);
    if (vocabularyLabel != null) {
      return vocabularyLabel;
    }
    String prefixedName = prefixedName(uri, prefixes);
    return prefixedName != null ? prefixedName : uri;
  }

  /**
   * The best literal among the given properties by the tenant's language priority: the literal
   * whose language tag comes first in {@code priority} wins, a literal without language tag comes
   * after all prioritised ones, any other literal after that; {@code null} when none of the
   * properties has a literal.
   */
  private static String bestLiteral(
      Model model, Resource resource, List<String> priority, List<Property> properties) {
    Statement best = null;
    int bestRank = Integer.MAX_VALUE;
    for (Property property : properties) {
      for (Statement statement :
          model.listStatements(resource, property, (RDFNode) null).toList()) {
        if (!statement.getObject().isLiteral()) {
          continue;
        }
        int rank = rankOf(statement.getObject().asLiteral().getLanguage(), priority);
        if (rank < bestRank) {
          best = statement;
          bestRank = rank;
        }
      }
    }
    return best != null ? best.getString() : null;
  }

  /**
   * The rank of a language tag: its index in the priority list, untagged after those, others last.
   */
  static int rankOf(String language, List<String> priority) {
    if (language == null || language.isEmpty()) {
      return priority.size();
    }
    String tag = language.toLowerCase(java.util.Locale.ROOT);
    for (int i = 0; i < priority.size(); i++) {
      String offered = priority.get(i).toLowerCase(java.util.Locale.ROOT);
      if (tag.equals(offered) || tag.startsWith(offered + "-")) {
        return i;
      }
    }
    return priority.size() + 1;
  }

  private static List<String> typeLabels(
      Model model,
      Resource resource,
      List<String> priority,
      VocabularyLabels vocabularyLabels,
      Map<String, String> prefixes) {
    List<String> types = new ArrayList<>();
    for (Statement statement : model.listStatements(resource, RDF.type, (RDFNode) null).toList()) {
      if (statement.getObject().isResource()) {
        types.add(
            labelOf(
                model, statement.getObject().asResource(), priority, vocabularyLabels, prefixes));
      }
    }
    return types;
  }

  /**
   * One row per property of the resource: the predicate's label and its values. {@code texts} are
   * the interface texts of the page language (feature 072), passed to the literal rendering.
   */
  private static List<Map<String, Object>> propertyRows(
      Model model,
      Resource root,
      List<String> priority,
      Set<String> imageIris,
      String imageUrlTemplate,
      VocabularyLabels vocabularyLabels,
      Map<String, String> prefixes,
      TenantConfiguration.RenderRules renderRules,
      TenantConfiguration.MapSettings mapSettings,
      Set<String> geometryIris,
      Statement mapTarget,
      String mapGeoJson,
      InterfaceTexts texts) {
    List<Map<String, Object>> rows = new ArrayList<>();
    for (Statement statement : model.listStatements(root, null, (RDFNode) null).toList()) {
      if (statement.getPredicate().equals(RDF.type)) {
        continue;
      }
      Map<String, Object> row = new LinkedHashMap<>();
      row.put(
          "predicate",
          labelOf(model, statement.getPredicate(), priority, vocabularyLabels, prefixes));
      row.put(
          "values",
          valueViews(
              model,
              statement,
              priority,
              imageIris,
              imageUrlTemplate,
              vocabularyLabels,
              prefixes,
              renderRules,
              mapSettings,
              geometryIris,
              mapTarget,
              mapGeoJson,
              texts));
      rows.add(row);
    }
    return rows;
  }

  private static List<Map<String, Object>> valueViews(
      Model model,
      Statement statement,
      List<String> priority,
      Set<String> imageIris,
      String imageUrlTemplate,
      VocabularyLabels vocabularyLabels,
      Map<String, String> prefixes,
      TenantConfiguration.RenderRules renderRules,
      TenantConfiguration.MapSettings mapSettings,
      Set<String> geometryIris,
      Statement mapTarget,
      String mapGeoJson,
      InterfaceTexts texts) {
    List<Map<String, Object>> views = new ArrayList<>();
    Map<String, Object> view = new LinkedHashMap<>();
    // Every key is always present (null when unused): SpEL map access fails on absent keys.
    view.put("text", "");
    view.put("link", null);
    view.put("nested", null);
    view.put("members", null);
    view.put("image", null);
    view.put("alt", null);
    view.put("map", null);
    view.put("mapIsland", false);
    RDFNode value = statement.getObject();
    if (value.isLiteral()) {
      // FR-HTML-06 (feature 031): the tenant's rendering rules, then the shipped defaults, decide
      // the text of a literal; no matching rule keeps the lexical form, as before. Feature 072
      // (FR-HTML-12, phase 2): the boolean renderer's yes/no are the interface texts of the page
      // language.
      view.put(
          "text",
          DataDrivenRendering.render(
              value.asLiteral(), statement.getPredicate().getURI(), renderRules, prefixes, texts));
      // FR-HTML-07 (feature 032): a geometry value gets a server-written link to the tenant's map
      // viewer next to its text. The link is built on the literal's lexical form, not on the
      // rendered text, so a rendering rule never changes the geometry the viewer receives. The
      // subject of a nested row is a blank node without a URI, so only a row of the described
      // resource itself carries the link in phase 1.
      if (mapSettings.viewerUrlTemplate() != null
          && statement.getSubject().isURIResource()
          && isGeometry(statement, geometryIris)) {
        view.put(
            "map",
            mapUrl(
                mapSettings.viewerUrlTemplate(),
                statement.getSubject().getURI(),
                value.asLiteral().getString()));
      }
      // Feature 053 (FR-HTML-06, phase 1): the first geometry value whose WKT parses to a supported
      // form carries the interactive map island next to its map viewer link.
      if (mapGeoJson != null && isMapTarget(statement, mapTarget)) {
        view.put("mapIsland", true);
      }
    } else if (value.isResource() && value.asResource().isURIResource()) {
      String uri = value.asResource().getURI();
      view.put("text", labelOf(model, value.asResource(), priority, vocabularyLabels, prefixes));
      view.put("link", uri);
      if (imageIris.contains(statement.getPredicate().getURI())) {
        // FR-HTML-14 (feature 024): a value of an image property is a picture. The page shows an
        // <img> written on the server, linked to the image's own URI like any other value.
        view.put("image", renditionUrl(imageUrlTemplate, uri));
        view.put("alt", altOf(model, value.asResource(), priority));
      }
    } else if (value.isAnon()) {
      // FR-RA-05 (feature 037): a class expression — owl:unionOf or owl:intersectionOf whose
      // object is an RDF list of named classes — renders as a readable list of member links
      // instead of the raw rdf:first/rdf:rest blank-node nesting. Every other blank node keeps
      // today's nested rendering.
      List<Map<String, String>> members =
          classExpressionMembers(model, statement, priority, vocabularyLabels, prefixes);
      if (members != null) {
        view.put("members", members);
      } else {
        view.put(
            "nested",
            propertyRows(
                model,
                value.asResource(),
                priority,
                imageIris,
                imageUrlTemplate,
                vocabularyLabels,
                prefixes,
                renderRules,
                mapSettings,
                geometryIris,
                mapTarget,
                mapGeoJson,
                texts));
      }
    }
    views.add(view);
    return views;
  }

  /**
   * The member classes of a class expression (FR-RA-05, feature 037): when the statement's
   * predicate is {@code owl:unionOf} or {@code owl:intersectionOf} and its object is a well-formed
   * RDF list whose members are all named resources, the members — each with its label, resolved
   * like any other value, and its URI as the link; {@code null} in every other case, in which case
   * the value keeps the nested blank-node rendering.
   */
  private static List<Map<String, String>> classExpressionMembers(
      Model model,
      Statement statement,
      List<String> priority,
      VocabularyLabels vocabularyLabels,
      Map<String, String> prefixes) {
    if (!CLASS_EXPRESSION_PREDICATES.contains(statement.getPredicate().getURI())) {
      return null;
    }
    List<Resource> members = listMembers(model, statement.getObject().asResource());
    if (members == null) {
      return null;
    }
    List<Map<String, String>> views = new ArrayList<>();
    for (Resource member : members) {
      if (!member.isURIResource()) {
        // Only named classes render as a readable list; a member that is itself a blank node (e.g.
        // a restriction) keeps the nested rendering of the whole value.
        return null;
      }
      Map<String, String> memberView = new LinkedHashMap<>();
      memberView.put("text", labelOf(model, member, priority, vocabularyLabels, prefixes));
      memberView.put("link", member.getURI());
      views.add(memberView);
    }
    return views;
  }

  /**
   * The members of an RDF list: the {@code rdf:first} of each node of the {@code rdf:rest} chain,
   * in order, up to {@code rdf:nil}. Returns {@code null} when the node is not a well-formed,
   * non-empty list — a missing or repeated {@code rdf:first}/{@code rdf:rest}, a literal member, a
   * chain that does not end in {@code rdf:nil}, or a cycle — so the caller can fall back to the
   * nested rendering.
   */
  private static List<Resource> listMembers(Model model, Resource head) {
    List<Resource> members = new ArrayList<>();
    Set<Resource> visited = new HashSet<>();
    Resource node = head;
    while (!isRdfNil(node)) {
      if (!visited.add(node)) {
        return null;
      }
      List<Statement> firsts = model.listStatements(node, RDF.first, (RDFNode) null).toList();
      List<Statement> rests = model.listStatements(node, RDF.rest, (RDFNode) null).toList();
      if (firsts.size() != 1
          || rests.size() != 1
          || !firsts.get(0).getObject().isResource()
          || !rests.get(0).getObject().isResource()) {
        return null;
      }
      members.add(firsts.get(0).getObject().asResource());
      node = rests.get(0).getObject().asResource();
    }
    return members.isEmpty() ? null : members;
  }

  /** Whether the resource is {@code rdf:nil}, the end of an RDF list. */
  private static boolean isRdfNil(Resource node) {
    return node.isURIResource() && RDF.nil.getURI().equals(node.getURI());
  }

  /**
   * The full IRIs of the tenant's image properties (FR-HTML-14): each prefixed name expanded with
   * the tenant's prefix map. A property whose prefix is not configured matches nothing — a
   * misconfiguration the page must not fail on.
   */
  private static Set<String> imageIris(List<String> imageProperties, Map<String, String> prefixes) {
    Set<String> iris = new HashSet<>();
    if (imageProperties == null) {
      return iris;
    }
    for (String prefixedName : imageProperties) {
      String iri = expand(prefixes, prefixedName);
      if (iri != null) {
        iris.add(iri);
      }
    }
    return iris;
  }

  /**
   * The full IRIs of the tenant's geometry predicates (FR-HTML-07, feature 032): each prefixed name
   * expanded with the tenant's prefix map, like the image properties. A predicate whose prefix is
   * not configured matches nothing — a misconfiguration the page must not fail on.
   */
  private static Set<String> geometryIris(
      List<String> geometryPredicates, Map<String, String> prefixes) {
    Set<String> iris = new HashSet<>();
    if (geometryPredicates == null) {
      return iris;
    }
    for (String prefixedName : geometryPredicates) {
      String iri = expand(prefixes, prefixedName);
      if (iri != null) {
        iris.add(iri);
      }
    }
    return iris;
  }

  /**
   * Whether a literal value is a geometry (FR-HTML-07, feature 032): its predicate is one of the
   * tenant's geometry predicates, or its datatype is the GeoSPARQL {@code wktLiteral}, whatever the
   * predicate.
   */
  private static boolean isGeometry(Statement statement, Set<String> geometryIris) {
    if (geometryIris.contains(statement.getPredicate().getURI())) {
      return true;
    }
    RDFNode value = statement.getObject();
    return value.isLiteral() && WKT_LITERAL_DATATYPE.equals(value.asLiteral().getDatatypeURI());
  }

  /**
   * The URL of the tenant's map viewer for a geometry value (FR-HTML-07, feature 032): the {@code
   * {uri}} placeholder replaced by the subject URI as-is, so the template may use it in a path as
   * well as in a query parameter, and the {@code {wkt}} placeholder replaced by the URL-encoded
   * lexical form of the geometry literal, because WKT holds spaces and parentheses.
   */
  private static String mapUrl(String viewerUrlTemplate, String subjectUri, String wkt) {
    return viewerUrlTemplate
        .replace("{uri}", subjectUri)
        .replace("{wkt}", URLEncoder.encode(wkt, StandardCharsets.UTF_8));
  }

  /**
   * Whether a statement is the geometry value that carries the interactive map island (feature
   * 053): the same subject, predicate and literal as the target found in the pre-pass. The
   * comparison is by content, because the row pass iterates the model again; a graph holds no
   * duplicate triples, so at most one value matches.
   */
  private static boolean isMapTarget(Statement statement, Statement target) {
    if (!statement.getSubject().isURIResource()
        || !statement.getSubject().getURI().equals(target.getSubject().getURI())
        || !statement.getPredicate().getURI().equals(target.getPredicate().getURI())
        || !statement.getObject().isLiteral()) {
      return false;
    }
    Literal value = statement.getObject().asLiteral();
    Literal targetValue = target.getObject().asLiteral();
    return value.getString().equals(targetValue.getString())
        && Objects.equals(value.getDatatypeURI(), targetValue.getDatatypeURI())
        && Objects.equals(value.getLanguage(), targetValue.getLanguage());
  }

  /**
   * The GeoJSON of the map island (feature 053): a feature collection with one feature — the parsed
   * geometry of the target value, its {@code id} the subject URI — so a later phase can add the
   * resource's other geometry values as more features without changing the shape. The subject URI
   * is escaped for embedding in a JSON data block inside a {@code <script>} element.
   */
  private static String featureCollection(String subjectUri, String geometryJson) {
    return "{\"type\":\"FeatureCollection\",\"features\":[{\"type\":\"Feature\",\"id\":\""
        + escapeJson(subjectUri)
        + "\",\"properties\":{},\"geometry\":"
        + geometryJson
        + "}]}";
  }

  /** Escapes a string for embedding in a JSON data block inside a {@code <script>} element. */
  private static String escapeJson(String value) {
    return value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        // keep the data block from breaking out of its <script> element
        .replace("<", "\\u003C")
        .replace(">", "\\u003E")
        .replace("\n", "\\n")
        .replace("\r", "\\r");
  }

  /**
   * Expands a prefixed name to a full IRI with the tenant's prefix map, or {@code null} when its
   * prefix is not configured.
   */
  private static String expand(Map<String, String> prefixes, String prefixedName) {
    int colon = prefixedName.indexOf(':');
    String prefix = colon > 0 ? prefixedName.substring(0, colon) : null;
    String namespace = prefix != null && prefixes != null ? prefixes.get(prefix) : null;
    return namespace == null ? null : namespace + prefixedName.substring(colon + 1);
  }

  /**
   * The prefixed name of an IRI (FR-HTML-10/11, feature 027): the prefix whose namespace is the
   * longest prefix of the IRI in the tenant's prefix map, e.g. {@code dct:title} for {@code
   * http://purl.org/dc/terms/title}; {@code null} when no configured namespace matches, in which
   * case the full IRI is shown.
   */
  private static String prefixedName(String iri, Map<String, String> prefixes) {
    if (prefixes == null) {
      return null;
    }
    String best = null;
    int bestLength = 0;
    for (Map.Entry<String, String> entry : prefixes.entrySet()) {
      String namespace = entry.getValue();
      if (namespace != null
          && namespace.length() > bestLength
          && iri.length() > namespace.length()
          && iri.startsWith(namespace)) {
        best = entry.getKey() + ":" + iri.substring(namespace.length());
        bestLength = namespace.length();
      }
    }
    return best;
  }

  /**
   * The {@code src} of an image (FR-HTML-14): the rendition URL built from the tenant's URL
   * template — the {@code {uri}} placeholder replaced by the URL-encoded image URI, so a thumbnail
   * service can take the image URI as a query parameter — or the image URI itself when the tenant
   * configures no template.
   */
  private static String renditionUrl(String imageUrlTemplate, String imageUri) {
    if (imageUrlTemplate == null || imageUrlTemplate.isBlank()) {
      return imageUri;
    }
    return imageUrlTemplate.replace("{uri}", URLEncoder.encode(imageUri, StandardCharsets.UTF_8));
  }

  /**
   * The alt text of an image (FR-HTML-14): its label by the tenant's language priority, then its
   * description ({@code dct:description}, {@code rdfs:comment}) by the same priority, else the
   * image URI.
   */
  private static String altOf(Model model, Resource image, List<String> priority) {
    String label = bestLiteral(model, image, priority, LABEL_PROPERTIES);
    if (label != null) {
      return label;
    }
    String description = bestLiteral(model, image, priority, DESCRIPTION_PROPERTIES);
    return description != null ? description : image.getURI();
  }

  /**
   * The status banner of a withdrawn or ended resource with the current interface texts (the base
   * bundle): the overload of before feature 072, kept so existing call sites render exactly as
   * before. See the full overload for the contract.
   */
  static Map<String, Object> statusBanner(
      Model model,
      Resource root,
      List<String> priority,
      VocabularyLabels vocabularyLabels,
      Map<String, String> prefixes,
      TenantConfiguration.RenderRules renderRules,
      TenantConfiguration.WithdrawnStatus withdrawnStatus,
      Function<String, String> successorDocumentUrl) {
    return statusBanner(
        model,
        root,
        priority,
        vocabularyLabels,
        prefixes,
        renderRules,
        withdrawnStatus,
        successorDocumentUrl,
        InterfaceTexts.defaults());
  }

  /**
   * The status banner of a withdrawn or ended resource (FR-URI-09, feature 060, phase 2, ADR 0088;
   * shared per subject since feature 068, phase 3, so a hash-URI document shows each withdrawn
   * term's status and successor with the term): the values of the tenant's status predicates on
   * {@code root} — a literal as its rendered text (the tenant's rendering rules apply, so an end
   * date shows as an ISO date and a boolean as yes/no), an IRI as its label with the link to its
   * URI — and, when a successor triple is present, the link to the successor; {@code null} when no
   * status triple is present, in which case the page renders byte-identical to before feature 060.
   * The banner is an addition to the page, not a replacement: the status and successor triples keep
   * their ordinary rows, and the RDF answers are never affected. The successor link is the
   * successor's own URI, mapped through {@code successorDocumentUrl} when a mapper is given
   * (feature 068, phase 3: the successor's document URL); a mapper that returns {@code null} keeps
   * the raw URI.
   *
   * <p>Feature 085 (FR-URI-09, ADR 0113) refines that successor mapping: the serving document
   * endpoint is tried first, then the tenant's other document endpoints in configuration order.
   * Collection endpoints are not candidates, and a successor no document endpoint matches keeps its
   * raw URI. The move's {@code Location} mapping is unchanged.
   *
   * <p>Feature 072 (FR-HTML-12, phase 2, ADR 0100): {@code texts} are the interface texts of the
   * negotiated page language — the boolean renderer's yes/no inside a literal status value, and the
   * banner's own labels, carried on the banner model as {@code statusLabel} and {@code
   * successorLabel} for the templates. A {@code null} {@code texts} keeps the base-bundle words.
   */
  static Map<String, Object> statusBanner(
      Model model,
      Resource root,
      List<String> priority,
      VocabularyLabels vocabularyLabels,
      Map<String, String> prefixes,
      TenantConfiguration.RenderRules renderRules,
      TenantConfiguration.WithdrawnStatus withdrawnStatus,
      Function<String, String> successorDocumentUrl,
      InterfaceTexts texts) {
    InterfaceTexts effectiveTexts = texts != null ? texts : InterfaceTexts.defaults();
    Set<String> statusIris = new HashSet<>();
    for (String predicate : withdrawnStatus.statusPredicates()) {
      String iri = expandPredicate(prefixes, predicate);
      if (iri != null) {
        statusIris.add(iri);
      }
    }
    String successorIri = expandPredicate(prefixes, withdrawnStatus.successorPredicate());
    List<Map<String, Object>> statuses = new ArrayList<>();
    Map<String, Object> successor = null;
    for (Statement statement : model.listStatements(root, null, (RDFNode) null).toList()) {
      String predicate = statement.getPredicate().getURI();
      if (statusIris.contains(predicate)) {
        RDFNode value = statement.getObject();
        Map<String, Object> status = new LinkedHashMap<>();
        // Every key is always present (null when unused): SpEL map access fails on absent keys.
        status.put("text", "");
        status.put("link", null);
        if (value.isLiteral()) {
          status.put(
              "text",
              DataDrivenRendering.render(
                  value.asLiteral(), predicate, renderRules, prefixes, effectiveTexts));
        } else if (value.isURIResource()) {
          status.put(
              "text", labelOf(model, value.asResource(), priority, vocabularyLabels, prefixes));
          status.put("link", value.asResource().getURI());
        } else {
          // A blank-node status value has no label to show; the row keeps its nested rendering.
          continue;
        }
        statuses.add(status);
      } else if (successor == null
          && predicate.equals(successorIri)
          && statement.getObject().isURIResource()) {
        String successorUri = statement.getObject().asResource().getURI();
        // Feature 068 (FR-URI-09, phase 3): the successor link points at the successor's document
        // URL when the endpoint's URI and path templates map it — the same mapping a move's
        // Location uses (ADR 0038). A successor that matches no template keeps its own URI, like a
        // move's Location does; a null mapper (the views without a document endpoint) keeps it too.
        String mapped =
            successorDocumentUrl != null ? successorDocumentUrl.apply(successorUri) : null;
        Map<String, Object> link = new LinkedHashMap<>();
        link.put(
            "text",
            labelOf(
                model, statement.getObject().asResource(), priority, vocabularyLabels, prefixes));
        link.put("link", mapped != null ? mapped : successorUri);
        successor = link;
      }
    }
    if (statuses.isEmpty()) {
      return null;
    }
    Map<String, Object> banner = new LinkedHashMap<>();
    banner.put("statuses", statuses);
    banner.put("successor", successor);
    // Feature 072 (FR-HTML-12, phase 2, ADR 0100): the banner's own labels follow the page
    // language too; the templates render them where the fixed words "Status:" and "Successor:"
    // stood, so the base-bundle words keep the page byte-identical.
    banner.put("statusLabel", effectiveTexts.text(InterfaceTexts.STATUS_LABEL));
    banner.put("successorLabel", effectiveTexts.text(InterfaceTexts.SUCCESSOR_LABEL));
    return banner;
  }

  /**
   * Expands a configured predicate of the withdrawn-status settings (FR-URI-09, feature 060) to a
   * full IRI: a prefixed name with the tenant's prefix map, a full IRI (it contains {@code ://}) as
   * it is; {@code null} when the prefix is not configured, so the predicate matches nothing — a
   * misconfiguration the page must not fail on, as with the image properties of FR-HTML-14.
   */
  private static String expandPredicate(Map<String, String> prefixes, String predicate) {
    int colon = predicate.indexOf(':');
    if (colon < 0) {
      return predicate;
    }
    String namespace = prefixes == null ? null : prefixes.get(predicate.substring(0, colon));
    if (namespace != null) {
      return namespace + predicate.substring(colon + 1);
    }
    return predicate.contains("://") ? predicate : null;
  }

  /** The list links of the document: its {@code hydra:view} targets. */
  private static List<String> listLinks(Model model, String documentUri) {
    List<String> links = new ArrayList<>();
    Property view = model.createProperty(HydraListPage.NS, "view");
    for (Statement statement :
        model.listStatements(model.createResource(documentUri), view, (RDFNode) null).toList()) {
      if (statement.getObject().isResource()) {
        links.add(statement.getObject().asResource().getURI());
      }
    }
    return links;
  }

  /** The members of a list page with their labels. */
  private static List<Map<String, String>> memberLabels(
      Model model,
      Resource collection,
      List<String> priority,
      VocabularyLabels vocabularyLabels,
      Map<String, String> prefixes) {
    List<Map<String, String>> members = new ArrayList<>();
    Property member = model.createProperty(HydraListPage.NS, "member");
    for (Statement statement : model.listStatements(collection, member, (RDFNode) null).toList()) {
      if (statement.getObject().isResource()) {
        Resource m = statement.getObject().asResource();
        Map<String, String> entry = new LinkedHashMap<>();
        entry.put("uri", m.getURI());
        entry.put("label", labelOf(model, m, priority, vocabularyLabels, prefixes));
        members.add(entry);
      }
    }
    return members;
  }
}
