package be.vlaanderen.omgeving.spiegel.config;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * One tenant (domain) of SPieGeL.
 *
 * @param base the tenant's public address; every URL SPieGeL sends is formed from it (ADR 0031,
 *     decision 7)
 * @param match the single rule that finds this tenant: a host name, a path prefix, or both (both
 *     must hold). May be omitted when SPieGeL serves a single tenant (AC-5.9)
 * @param defaultDataSource name of the tenant's default data source, used by endpoints that do not
 *     name one
 * @param endpoints the tenant's endpoints by name. When empty, SPieGeL applies the default set (ADR
 *     0031, decision 13)
 * @param jsonLdContext the path of the tenant's frozen JSON-LD context, served by SPieGeL itself
 *     (ADR 0017, decision 4), such as {@code /context/v1.jsonld}; may be omitted, in which case the
 *     tenant's descriptions refer to no context URI
 * @param largeProperties the properties whose values are served as a paged Hydra list rather than
 *     in the description, as prefixed names such as {@code skos:narrower} (ADR 0015); empty when
 *     the tenant declares none
 * @param inverseProperties the predicates through which incoming relations are served as a paged
 *     Hydra list on a document URI with {@code ?_inverse=…}, as prefixed names such as {@code
 *     skos:broader} (FR-HTML-05, ADR 0015); only these predicates are answered as an inverse list,
 *     any other predicate gets the 404 problem; empty when the tenant declares none
 * @param pageSize the number of members per page of a large property's list (ADR 0015, decision 7);
 *     {@link #DEFAULT_PAGE_SIZE} when omitted, at most {@link #MAX_PAGE_SIZE}
 * @param title the tenant's human-readable title, used in the dataset description (FR-META-01) and
 *     as the default title of its HTML pages; may be omitted
 * @param description the tenant's human-readable description, used in the dataset description
 *     (FR-META-01); may be omitted
 * @param publisher the IRI of the tenant's publisher, as {@code dct:publisher} of the dataset
 *     description (FR-META-01); may be omitted
 * @param licence the IRI of the tenant's licence (FR-META-02), sent as a {@code Link} header with
 *     {@code rel="license"} on every response and shown on every HTML page; may be omitted
 * @param version the version of the tenant's data, e.g. {@code "2026.01"} (FR-META-01, feature
 *     025): published as {@code pav:version} of the dataset description, part of its entity tag,
 *     and the anchor of the sitemap's {@code lastmod} together with {@code releaseDate}; may be
 *     omitted. Sits with the other configured dataset facts, directly after {@code licence}
 * @param releaseDate the ISO release date of the tenant's data (FR-META-01, FR-HTML-16, feature
 *     025): published as {@code pav:createdOn} of the dataset description and used as the {@code
 *     lastmod} of every sitemap entry, which falls back to the compute date when absent; may be
 *     omitted
 * @param languages the tenant's language priority list for HTML pages (FR-HTML-12), e.g. {@code
 *     [nl, en]}; the first is the default. Empty when not configured
 * @param accessLevels the tenant's role-to-access-level mapping (FR-AC-02): role name to level name
 *     ({@code PUBLIC}, {@code INTERNAL}, {@code CONFIDENTIAL}, {@code SECRET}, {@code TOP_SECRET});
 *     a caller's level is the highest level granted to any of their roles
 * @param examples the tenant's example SPARQL queries (FR-SPARQL-04): each an {@code .rq} file
 *     under version control, listed on the front page and the {@code /sparql} editor page and
 *     opened in the editor through its URL; empty when the tenant configures none
 * @param portalSource the source of the domain list of the tenant's {@code portal} endpoint
 *     (FR-HTML-08, feature 026): {@code configuration} (the tenant configuration, the default),
 *     {@code catalogue} (the domains discovered from the umbrella tenant's own catalogue) or {@code
 *     both} (merged, catalogue entries keyed by URI so duplicates collapse); may be omitted. Only
 *     read on the umbrella tenant that has the {@code portal} endpoint
 * @param portalQuery the query that discovers the domains from the umbrella tenant's default data
 *     source when {@code portalSource} is {@code catalogue} or {@code both} (FR-HTML-08, feature
 *     026): the first variable is the domain's subject, {@code ?title} and {@code ?description} its
 *     optional title and description; the shipped default when omitted
 *     <p>Insertion position (feature 026): {@code portalSource} and {@code portalQuery} are
 *     appended after {@code sitemapQueries}, so the positional meaning of every existing component
 *     is unchanged.
 * @param imageProperties the properties whose values are pictures, as prefixed names such as {@code
 *     foaf:depiction} (FR-HTML-14): the HTML pages render such a value as an {@code <img>} instead
 *     of only a link; the shared defaults ({@code foaf:depiction}, {@code schema:image}, {@code
 *     foaf:img}) apply when the tenant configures none. The prefixed names are expanded with the
 *     tenant's {@code prefixes} map
 * @param imageUrlTemplate the rendition URL template for images (FR-HTML-14), with the {@code
 *     {uri}} placeholder replaced by the URL-encoded image URI, e.g. a thumbnail service; may be
 *     omitted, in which case the image URI itself is the {@code src} of the {@code <img>}
 * @param imageHosts the host names that serve the tenant's images (FR-HTML-14): they are allowed in
 *     the {@code img-src} directive of the Content-Security-Policy of the HTML pages, next to
 *     {@code 'self'}; empty when the tenant configures none
 *     <p>Insertion position (feature 024): like {@link
 *     be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration}, the three
 *     image settings are <strong>appended after {@code portalQuery}</strong> so that every existing
 *     positional argument keeps its meaning.
 * @param labelSources the tenant's label sources for terms of external vocabularies (FR-HTML-11,
 *     feature 027, ADR 0021): reviewed extracts of external vocabularies as classpath resources,
 *     e.g. {@code vocabularies/dcterms.ttl}, consulted for a label on the HTML pages after the
 *     description graph itself and before the fallback of a prefixed name or the full IRI; may be
 *     omitted. Vocabularies are never fetched from the web.
 *     <p>Insertion position (feature 027): {@code labelSources} is <strong>appended after {@code
 *     imageHosts}</strong> as one single component, so the positional meaning of every existing
 *     component is unchanged.
 * @param layouts the tenant's page-layout rules (FR-HTML-03, feature 028): the first rule whose
 *     {@code type} matches an {@code rdf:type} of the described resource or whose {@code pattern}
 *     matches the resource URI selects the Thymeleaf template of the HTML page; when no rule
 *     matches, the default {@code description} template renders the page; empty when the tenant
 *     configures none
 *     <p>Insertion position (feature 028): {@code layouts} is <strong>appended after {@code
 *     labelSources}</strong> (which feature 027 appended after {@code imageHosts}) as ONE component
 *     (the {@link LayoutsProperties} group record), so every existing positional argument keeps its
 *     meaning.
 * @param eventStreams the tenant's event streams (FR-ES-01, FR-META-01, feature 029, ADR 0023):
 *     each published in the dataset description at {@code /.well-known/void} as a {@code
 *     dcat:DataService} linked from the dataset via {@code dcat:accessService}; empty when the
 *     tenant configures none
 * @param dumps the tenant's dumps (FR-META-01, feature 029, ADR 0023): each published in the
 *     dataset description like an event stream, as a {@code dcat:DataService} via {@code
 *     dcat:accessService}; empty when the tenant configures none
 *     <p>Insertion position (feature 029): {@code eventStreams} and {@code dumps} are
 *     <strong>appended after {@code layouts}</strong> (which feature 028 appended after {@code
 *     labelSources}, which feature 027 appended after {@code imageHosts}), not inserted among the
 *     earlier components, so every existing positional argument keeps its meaning.
 * @param hierarchy the tenant's thesaurus hierarchy settings (FR-HTML-05, feature 030): when {@code
 *     enabled}, the HTML document page of a {@code skos:ConceptScheme} shows the scheme's top
 *     concepts and their narrower descendants up to {@code maxDepth} (default 3), bounded by {@code
 *     maxNodes} (default 100), as a nested list of links; the hierarchy is fetched with one bounded
 *     SPARQL query on the tenant's default data source at the public access level and cached per
 *     boot per resource; may be omitted, in which case the section is disabled
 *     <p>Insertion position (feature 030): {@code hierarchy} is <strong>appended after {@code
 *     dumps}</strong> (which feature 029 appended after {@code layouts}) as ONE component (the
 *     {@link HierarchyProperties} group record), so every existing positional argument keeps its
 *     meaning.
 * @param renderRules the tenant's data-dependent rendering rules (FR-HTML-06, feature 031): the
 *     first rule whose {@code datatype} matches a literal's datatype or whose {@code predicate}
 *     matches the statement's predicate selects how the literal is rendered on the HTML pages; when
 *     no rule matches, the literal's lexical form is shown. The shipped defaults (a {@code date}
 *     rule for {@code xsd:date} and {@code xsd:dateTime}, a {@code boolean} rule for {@code
 *     xsd:boolean}) stay active unless the tenant redeclares them, e.g. with renderer {@code
 *     default} to disable one; empty when the tenant configures none
 *     <p>Insertion position (feature 031): {@code renderRules} is <strong>appended after {@code
 *     hierarchy}</strong> (which feature 030 appended after {@code dumps}) as ONE component (the
 *     {@link RenderRulesProperties} group record), so every existing positional argument keeps its
 *     meaning.
 * @param mapSettings the tenant's map settings (FR-HTML-07, feature 032, phase 1): the URL template
 *     of the map viewer that a geometry value on the HTML pages links to, and the predicates whose
 *     literal values count as geometries; a tenant that configures none gets no map link and its
 *     pages render exactly as before
 *     <p>Insertion position (feature 032): {@code mapSettings} is <strong>appended after {@code
 *     renderRules}</strong> (which feature 031 appended after {@code hierarchy}, which feature 030
 *     appended after {@code dumps}) as ONE component (the {@link MapSettingsProperties} group
 *     record), so every existing positional argument keeps its meaning.
 * @param portalEntries the externally published domains added to the tenant's {@code portal}
 *     endpoint as configured entries (FR-HTML-08, feature 033): domains published by other services
 *     that are not tenants of this deployment, each with a {@code name}, an optional {@code
 *     description} and the {@code url} of the external domain's front page; listed on the portal
 *     page and in its {@code dcat:Catalog} next to the configured tenants and the discovered
 *     catalogue domains, in every source mode, merged by URI (an entry whose URI is already listed
 *     does not double it); empty when the tenant configures none. Only read on the tenant that has
 *     the {@code portal} endpoint
 *     <p>Insertion position (feature 033): {@code portalEntries} is <strong>appended after {@code
 *     mapSettings}</strong> (which feature 032 appended after {@code renderRules}) as ONE component
 *     (the {@link PortalEntriesProperties} group record), so every existing positional argument
 *     keeps its meaning.
 * @param distributions the tenant's distribution rules (FR-HTML-13, feature 036, ADR 0019): links
 *     to the other distributions of the same thing, e.g. its feature in an OGC API Features
 *     collection or a map viewer centred on it. Every rule whose {@code type} matches an {@code
 *     rdf:type} of the described resource or whose {@code pattern} matches the resource URI applies
 *     — all matching rules are shown, in configuration order, as an 'Also available as' section on
 *     the HTML document page; a rule with a {@code mediaType} also produces a {@code <link
 *     rel="alternate">} in the page's head and a {@code Link} header with {@code rel="alternate"}
 *     on the HTML response; empty when the tenant configures none
 *     <p>Insertion position (feature 036): {@code distributions} is <strong>appended after {@code
 *     portalEntries}</strong> (which feature 033 appended after {@code mapSettings}) as ONE
 *     component (the {@link DistributionsProperties} group record), so every existing positional
 *     argument keeps its meaning.
 * @param eventStream the tenant's event stream settings (FR-ES-01, feature 038, phase 2): the
 *     {@code query} that selects the domain's recent events (moves, removals, new versions) for an
 *     {@code events} endpoint and the {@code max-events} bound (50 when omitted); may be omitted,
 *     in which case the shipped default query applies
 *     <p>Insertion position (feature 038): {@code eventStream} is <strong>appended after {@code
 *     distributions}</strong> (which feature 036 appended after {@code portalEntries}) as ONE
 *     component (the {@link EventStreamProperties} group record), so every existing positional
 *     argument keeps its meaning.
 * @param searchSettings the tenant's keyword-search settings (FR-SRCH-01, feature 035): the query
 *     template that runs the data source's own full-text index, with the {@code {query}}
 *     placeholder replaced by the escaped keyword, and the maximum number of results per search;
 *     may be omitted, in which case the shipped defaults apply (the Virtuoso {@code bif:contains}
 *     template on labels, 50 results). Only read on the tenant that has the {@code search} endpoint
 *     <p>Insertion position (feature 035): {@code searchSettings} is <strong>appended after {@code
 *     eventStream}</strong> (which feature 038 appended after {@code distributions}, which feature
 *     036 appended after {@code portalEntries}) as ONE component (the {@link
 *     SearchSettingsProperties} group record), so every existing positional argument keeps its
 *     meaning.
 *     <p>Within the group record, feature 054 (FR-SRCH-02) appended {@code sources} and {@code
 *     maxMergedResults} after {@code maxResults}, so every existing positional argument of the
 *     group keeps its meaning too.
 * @param eventPublishing the tenant's event publishing settings (FR-ES-01, feature 044, phase 1
 *     write side; phase 2, feature 062, ADR 0090): whether the moves and removals that SPieGeL
 *     detects in the data are published to the domain's event stream, each POSTed as a small JSON
 *     document to the {@code inbox-url}, and — since phase 2 — whether the delivery is asynchronous
 *     on a background executor with bounded retry; may be omitted, in which case nothing is
 *     published
 *     <p>Insertion position (feature 044): {@code eventPublishing} is <strong>appended after {@code
 *     searchSettings}</strong> (which feature 035 appended after {@code eventStream}) as ONE
 *     component (the {@link EventPublishingProperties} group record), so every existing positional
 *     argument keeps its meaning.
 * @param cacheRefresh the tenant's background cache-refresh settings (NFR-PERF-02, feature 048,
 *     phase 1, ADR 0075): when {@code enabled}, cached descriptions expire {@code ttlSeconds} after
 *     they were stored and a background refresher reloads them {@code refreshAheadSeconds} before
 *     that expiry, so a request never waits for the store; when a reload fails, the stale entry may
 *     be served up to {@code maxStaleSeconds} (stale-if-error) and is dropped after; may be
 *     omitted, in which case the refresh is disabled and the cache behaves exactly as before
 *     feature 048
 *     <p>Insertion position (feature 048): {@code cacheRefresh} is <strong>appended after {@code
 *     eventPublishing}</strong> (which feature 044 appended after {@code searchSettings}) as ONE
 *     component (the {@link CacheRefreshProperties} group record), so every existing positional
 *     argument keeps its meaning.
 * @param queryEditor the tenant's federated query editor settings (FR-HTML-08, feature 052, phase
 *     3, ADR 0025): when {@code enabled}, the tenant serves an editor page at {@code /editor} with
 *     a SPARQL query textarea and a results area, wired to Comunica for client-side federated
 *     querying over the tenant's published sources; the pinned {@code comunicaVersion} selects the
 *     Comunica browser build loaded from the pinned CDN URL; may be omitted, in which case the
 *     editor is disabled and the tenant answers 404 on {@code /editor}, exactly as before
 *     <p>Insertion position (feature 052): {@code queryEditor} is <strong>appended after {@code
 *     cacheRefresh}</strong> (which feature 048 appended after {@code eventPublishing}) as ONE
 *     component (the {@link QueryEditorProperties} group record), so every existing positional
 *     argument keeps its meaning.
 * @param withdrawnStatus the tenant's withdrawn-status settings (FR-URI-09, feature 060, phase 2,
 *     ADR 0088): the {@code status-predicates} whose presence on the described resource marks it as
 *     withdrawn or ended (the shipped defaults {@code owl:deprecated}, {@code adms:status},{@code
 *     prov:invalidatedAtTime} apply when omitted) and the {@code successor-predicate} that names
 *     its successor (default {@code dct:isReplacedBy}); when a status triple is present, the HTML
 *     document page shows a status banner at the top with the status value and, when a successor
 *     exists, a link to it; may be omitted, in which case the shipped defaults apply and pages
 *     without a status triple render byte-identical to before feature 060
 *     <p>Insertion position (feature 060): {@code withdrawnStatus} is <strong>appended after {@code
 *     queryEditor}</strong> (which feature 052 appended after {@code cacheRefresh}) as ONE
 *     component (the {@link WithdrawnStatusProperties} group record), so every existing positional
 *     argument keeps its meaning.
 * @param licencePerLevel the tenant's per-access-level licence overrides (FR-META-02, feature 092,
 *     ADR 0120): access-level name to licence IRI. A caller at a level with an entry sees that
 *     licence instead of the tenant default {@link #licence()}; a level without an entry falls back
 *     to the default; may be omitted, in which case every caller sees the default exactly as before
 *     feature 092
 *     <p>Insertion position (feature 092): {@code licencePerLevel} is <strong>appended after {@code
 *     withdrawnStatus}</strong> (which feature 060 appended after {@code queryEditor}) as ONE
 *     component, so every existing positional argument keeps its meaning.
 */
public record TenantProperties(
    URI base,
    Match match,
    String defaultDataSource,
    Map<String, EndpointProperties> endpoints,
    String jsonLdContext,
    List<String> largeProperties,
    List<String> inverseProperties,
    Integer pageSize,
    Map<String, String> prefixes,
    String title,
    String description,
    URI publisher,
    URI licence,
    String version,
    LocalDate releaseDate,
    Map<String, String> accessLevels,
    List<String> languages,
    List<ExampleProperties> examples,
    List<BlockProperties> blocks,
    List<BlockProperties> sitemapQueries,
    String portalSource,
    String portalQuery,
    List<String> imageProperties,
    String imageUrlTemplate,
    List<String> imageHosts,
    LabelSourcesProperties labelSources,
    LayoutsProperties layouts,
    List<AccessPointProperties> eventStreams,
    List<AccessPointProperties> dumps,
    HierarchyProperties hierarchy,
    RenderRulesProperties renderRules,
    MapSettingsProperties mapSettings,
    PortalEntriesProperties portalEntries,
    DistributionsProperties distributions,
    EventStreamProperties eventStream,
    SearchSettingsProperties searchSettings,
    EventPublishingProperties eventPublishing,
    CacheRefreshProperties cacheRefresh,
    QueryEditorProperties queryEditor,
    WithdrawnStatusProperties withdrawnStatus,
    Map<String, URI> licencePerLevel) {

  /**
   * The page size of a large property's list when the tenant configures none (ADR 0015, decision
   * 7).
   */
  public static final int DEFAULT_PAGE_SIZE = 100;

  /** The largest page size a tenant may configure for a large property's list. */
  public static final int MAX_PAGE_SIZE = 1000;

  public TenantProperties {
    if (largeProperties == null) {
      largeProperties = List.of();
    }
    if (inverseProperties == null) {
      inverseProperties = List.of();
    }
    if (prefixes == null) {
      prefixes = Map.of();
    }
    if (examples == null) {
      examples = List.of();
    }
    if (blocks == null) {
      blocks = List.of();
    }
    if (sitemapQueries == null) {
      sitemapQueries = List.of();
    }
    if (imageProperties == null) {
      imageProperties = List.of();
    }
    if (imageHosts == null) {
      imageHosts = List.of();
    }
    if (layouts == null) {
      layouts = new LayoutsProperties(List.of());
    }
    if (eventStreams == null) {
      eventStreams = List.of();
    }
    if (dumps == null) {
      dumps = List.of();
    }
    if (renderRules == null) {
      renderRules = new RenderRulesProperties(List.of());
    }
    if (mapSettings == null) {
      mapSettings = new MapSettingsProperties(null, List.of(), null, null, false, null);
    }
    if (portalEntries == null) {
      portalEntries = new PortalEntriesProperties(List.of());
    }
    if (distributions == null) {
      distributions = new DistributionsProperties(List.of());
    }
    if (searchSettings == null) {
      searchSettings = new SearchSettingsProperties(null, null, List.of(), null);
    }
    if (licencePerLevel == null) {
      licencePerLevel = Map.of();
    }
  }

  /**
   * One access point of a tenant's dataset (FR-ES-01, FR-META-01, feature 029, ADR 0023): an event
   * stream or a dump, published in the dataset description as a {@code dcat:DataService} with the
   * {@code name} as {@code dct:title}, the {@code endpointUrl} as {@code dcat:endpointURL} and,
   * when given, the {@code mediaType} as {@code dcat:mediaType}.
   */
  public record AccessPointProperties(String name, URI endpointUrl, String mediaType) {}

  /**
   * One front-page content block of a tenant (FR-HTML-09): a {@code query} whose rows are listed on
   * the front page (the first variable is the linked subject, {@code ?label} its label), at most
   * {@code limit} entries (100 when omitted).
   */
  public record BlockProperties(String name, String query, Integer limit) {}

  /**
   * One example SPARQL query of a tenant (FR-SPARQL-04): the {@code .rq} {@code file} under version
   * control (a classpath resource such as {@code examples/count-resources.rq}), shown under {@code
   * name} with a plain-language {@code description}.
   */
  public record ExampleProperties(String name, String file, String description) {}

  /** The rule that matches an incoming request to this tenant. */
  public record Match(String host, String pathPrefix) {}

  /**
   * The label sources of a tenant (FR-HTML-11, feature 027, ADR 0021): reviewed extracts of
   * external vocabularies as classpath resources, e.g. {@code vocabularies/dcterms.ttl}, each
   * holding per term its labels ({@code rdfs:label}, {@code skos:prefLabel}, {@code dct:title}).
   *
   * @param files the classpath resources of the vocabulary extracts, consulted in order
   * @param crossDomainFiles the classpath resources of the cross-domain extracts (feature 094, spec
   *     094, ADR 0122): an explicit, separate component — not a path convention — so that only
   *     these files join the configuration version and the entity tags (AC-2.5); vocabulary
   *     extracts and tenants without cross-domain extracts keep their exact legacy versions, tags
   *     and pages (AC-3.1). Appended after {@code files} per the insertion-position rule of ADR
   *     0054, decision 5; may be omitted.
   */
  public record LabelSourcesProperties(List<String> files, List<String> crossDomainFiles) {

    // @ConstructorBinding pins the canonical constructor now that the convenience constructor
    // below keeps old call sites compiling: Spring Boot deduces a bind constructor only when at
    // most one candidate is non-private, so without this annotation the label-sources binding
    // silently stops (same pattern as EndpointProperties and DataSourceProperties).
    @ConstructorBinding
    public LabelSourcesProperties {}

    /**
     * Constructor with only the vocabulary extracts (the signature before {@code crossDomainFiles}
     * was appended), so existing call sites keep their meaning.
     */
    public LabelSourcesProperties(List<String> files) {
      this(files, List.of());
    }
  }

  /**
   * The page-layout rules of a tenant (FR-HTML-03, feature 028), evaluated in order on the HTML
   * document page: the first matching rule selects its {@code template}; when no rule matches, the
   * default {@code description} template renders the page.
   */
  public record LayoutsProperties(List<LayoutRuleProperties> rules) {
    public LayoutsProperties {
      rules = rules == null ? List.of() : List.copyOf(rules);
    }
  }

  /**
   * The thesaurus hierarchy settings of a tenant (FR-HTML-05, feature 030): when {@code enabled},
   * the HTML document page of a {@code skos:ConceptScheme} shows a hierarchy section with the
   * scheme's top concepts and their narrower descendants as a nested list of links, fetched with
   * one bounded SPARQL query on the tenant's default data source at the public access level and
   * cached per boot per resource. All three settings may be omitted; the bootstrap applies the
   * defaults (disabled, depth 3, 100 nodes).
   *
   * @param enabled whether the hierarchy section is shown; {@code false} when omitted
   * @param maxDepth the maximum depth of the narrower descendants below the top concepts; 3 when
   *     omitted
   * @param maxNodes the maximum number of nodes the hierarchy query may return; 100 when omitted
   */
  public record HierarchyProperties(Boolean enabled, Integer maxDepth, Integer maxNodes) {}

  /**
   * The data-dependent rendering rules of a tenant (FR-HTML-06, feature 031), evaluated in order
   * when a literal value is rendered on the HTML pages: the first matching rule selects its
   * renderer; when no rule matches, the literal's lexical form is shown.
   */
  public record RenderRulesProperties(List<RenderRuleProperties> rules) {
    public RenderRulesProperties {
      rules = rules == null ? List.of() : List.copyOf(rules);
    }
  }

  /**
   * One data-dependent rendering rule (FR-HTML-06, feature 031): a {@code renderer} kind ({@code
   * date}, {@code boolean} or {@code default}) and exactly one selector — either a {@code datatype}
   * (a full IRI or a prefixed name, matched against the literal's datatype) or a {@code predicate}
   * (a full IRI or a prefixed name, matched against the statement's predicate). Validated when the
   * bootstrap maps the properties to the web adapter's configuration.
   */
  public record RenderRuleProperties(String datatype, String predicate, String renderer) {}

  /**
   * One page-layout rule (FR-HTML-03, feature 028): a {@code template} (a Thymeleaf template name)
   * and exactly one selector — either a {@code type} (a full IRI or a prefixed name, matched
   * against the {@code rdf:type}s of the described resource) or a {@code pattern} (a Java regex
   * matched against the entire resource URI). Validated when the bootstrap maps the properties to
   * the web adapter's configuration.
   */
  public record LayoutRuleProperties(String template, String type, String pattern) {}

  /**
   * The map settings of a tenant (FR-HTML-07, feature 032, phase 1; FR-HTML-06, feature 053, phase
   * 1): a server-written link to an external map viewer next to a geometry value on the HTML pages,
   * and — when {@code interactiveEnabled} — an interactive map island on the HTML document page of
   * a resource that carries a geometry value, next to that link.
   *
   * @param viewerUrlTemplate the URL template of the map viewer, with the {@code {uri}} placeholder
   *     replaced by the subject URI of the described resource and the {@code {wkt}} placeholder
   *     replaced by the URL-encoded lexical form of the geometry literal, e.g. {@code
   *     https://viewer.example.org/map?uri={uri}&wkt={wkt}}; may be omitted, in which case no map
   *     link is shown and pages render exactly as before
   * @param geometryPredicates the predicates whose literal values count as geometries, as prefixed
   *     names expanded with the tenant's prefix map, e.g. {@code geo:hasGeometry}; empty when the
   *     tenant configures none. A literal value also counts as a geometry when its datatype is
   *     {@code <http://www.opengis.net/ont/geosparql#wktLiteral>}, whatever its predicate
   * @param tileHost the host that serves the map tiles of the interactive map, as a CSP host source
   *     with its scheme, e.g. {@code https://tile.openstreetmap.org}; may be omitted, in which case
   *     the map renders the geometry without a tile layer
   * @param libraryUrl the pinned URL of the browser map library (a Leaflet build) that the map
   *     island loads in the visitor's browser; may be omitted, in which case the pinned default of
   *     the web adapter applies. Must be a pinned {@code https} URL — a moving target such as
   *     {@code latest} fails the boot at the mapping in the bootstrap
   * @param interactiveEnabled whether the HTML document page of a resource that carries a geometry
   *     value shows an interactive map island next to the map viewer link; may be omitted, in which
   *     case the map is disabled and pages render exactly as before feature 053
   * @param stylesheetUrl the pinned URL of the map library's stylesheet (the Leaflet CSS) that the
   *     map island loads in the visitor's browser; may be omitted, in which case the pinned default
   *     of the web adapter applies. Must be a pinned {@code https} URL — a moving target such as
   *     {@code latest} fails the boot at the mapping in the bootstrap, like the library URL. The
   *     stylesheet host joins the page's {@code style-src} and {@code img-src} on island pages only
   *     (Leaflet resolves its marker images relative to the CSS URL)
   *     <p>Insertion position (feature 053): {@code tileHost}, {@code libraryUrl} and {@code
   *     interactiveEnabled} are <strong>appended at the END</strong> of the {@link
   *     MapSettingsProperties} group record (after {@code geometryPredicates}), so every existing
   *     positional argument keeps its meaning.
   *     <p>Insertion position (feature 053 amendment, 2026-12-24): {@code stylesheetUrl} is
   *     <strong>appended after {@code interactiveEnabled}</strong> as the LAST component, so every
   *     existing positional argument keeps its meaning.
   */
  public record MapSettingsProperties(
      String viewerUrlTemplate,
      List<String> geometryPredicates,
      String tileHost,
      String libraryUrl,
      Boolean interactiveEnabled,
      String stylesheetUrl) {
    public MapSettingsProperties {
      geometryPredicates = geometryPredicates == null ? List.of() : List.copyOf(geometryPredicates);
    }
  }

  /**
   * The externally published domains of a tenant (FR-HTML-08, feature 033): domains published by
   * other services — not tenants of this deployment — that are added to the tenant's {@code portal}
   * endpoint as configured entries.
   *
   * @param entries the configured entries, in configuration order
   */
  public record PortalEntriesProperties(List<PortalEntryProperties> entries) {
    public PortalEntriesProperties {
      entries = entries == null ? List.of() : List.copyOf(entries);
    }
  }

  /**
   * One externally published domain as a configured portal entry (FR-HTML-08, feature 033): the
   * domain's {@code name}, an optional short {@code description} and the {@code url} of its front
   * page. Validated when the bootstrap maps the properties to the web adapter's configuration.
   */
  public record PortalEntryProperties(String name, String description, URI url) {}

  /**
   * The distribution rules of a tenant (FR-HTML-13, feature 036, ADR 0019): links to the other
   * distributions of the same thing, shown as an 'Also available as' section on the HTML document
   * page; a rule with a {@code mediaType} also feeds the page's {@code <link rel="alternate">} and
   * the {@code Link} header of the HTML response.
   *
   * @param rules the configured rules, evaluated in configuration order
   */
  public record DistributionsProperties(List<DistributionRuleProperties> rules) {
    public DistributionsProperties {
      rules = rules == null ? List.of() : List.copyOf(rules);
    }
  }

  /**
   * One distribution rule (FR-HTML-13, feature 036): a {@code label}, a {@code urlTemplate} with
   * the {@code {uri}} placeholder replaced by the resource URI, an optional {@code mediaType} and
   * exactly one selector — either a {@code type} (a full IRI or a prefixed name, matched against
   * the {@code rdf:type}s of the described resource) or a {@code pattern} (a Java regex matched
   * against the entire resource URI). Validated when the bootstrap maps the properties to the web
   * adapter's configuration.
   */
  public record DistributionRuleProperties(
      String label, String urlTemplate, String mediaType, String type, String pattern) {}

  /**
   * The event stream settings of a tenant (FR-ES-01, feature 038, phase 2): the {@code query} that
   * selects the domain's recent events for an {@code events} endpoint — a SELECT whose first
   * variable is the affected resource, with optional {@code ?date} and {@code ?type} — and the
   * {@code maxEvents} bound. Both may be omitted; the bootstrap applies the shipped defaults (the
   * default query selecting resources with a {@code dct:isReplacedBy} or {@code spiegel:removed}
   * marker, most recent first, and 50 events). Validated when the bootstrap maps the properties to
   * the web adapter's configuration.
   */
  public record EventStreamProperties(String query, Integer maxEvents) {}

  /**
   * The keyword-search settings of a tenant (FR-SRCH-01, feature 035; FR-SRCH-02, feature 054): the
   * query template that runs the data source's own full-text index behind the search port, with the
   * {@code {query}} placeholder (inside a double-quoted string literal) replaced by the escaped
   * keyword, and the maximum number of results per search. All may be omitted; the bootstrap
   * applies the defaults (the Virtuoso {@code bif:contains} template on labels, 50 results).
   *
   * <p>When {@code sources} names several data sources (FR-SRCH-02, feature 054, ADR 0082), one
   * search request queries all of them and merges their hits — deduplicated by resource IRI, at
   * most {@code maxMergedResults} — instead of only the endpoint's data source; a source that fails
   * or times out is skipped, metered and logged. With no {@code sources} the behaviour is exactly
   * feature 035's.
   *
   * @param queryTemplate the search query template with the {@code {query}} placeholder; the
   *     shipped default when omitted
   * @param maxResults the maximum number of results per search; 50 when omitted. In cross-source
   *     search (feature 054) it is also each source's own ceiling on the hits it contributes
   * @param sources the names of the data sources one search request queries and merges (FR-SRCH-02,
   *     feature 054); empty when omitted, which keeps the single-source behaviour of feature 035
   * @param maxMergedResults the maximum number of merged hits of a cross-source search (feature
   *     054); the tenant's {@code maxResults} when omitted, so the bound preserves the
   *     single-source ceiling
   */
  public record SearchSettingsProperties(
      String queryTemplate, Integer maxResults, List<String> sources, Integer maxMergedResults) {}

  /**
   * The event publishing settings of a tenant (FR-ES-01, feature 044, phase 1 write side; phase 2,
   * feature 062, ADR 0090): when {@code enabled}, the moves and removals that SPieGeL detects in
   * the data (FR-URI-08/10, feature 011) are published to the domain's event stream — each event
   * POSTed as a small JSON document to the {@code inboxUrl}, using only the JDK's HTTP client. All
   * may be omitted, in which case nothing is published. An {@code enabled} publishing without an
   * {@code inboxUrl} fails the boot when the bootstrap maps the properties to the web adapter's
   * configuration.
   *
   * <p>Since phase 2 (feature 062) the delivery may be {@code async}: the event is then queued and
   * delivered on a background executor, so the request thread never waits for the inbox, and a
   * failed delivery is retried up to {@code maxAttempts} times with {@code backoffSeconds} between
   * attempts, after which the event is dropped, logged and metered. With {@code async} omitted (or
   * false) the delivery is synchronous with a single best-effort attempt, exactly as feature 044
   * shipped it; {@code maxAttempts} and {@code backoffSeconds} only apply to the asynchronous
   * delivery.
   *
   * @param enabled whether detected moves and removals are published; {@code false} when omitted
   * @param inboxUrl the URL of the inbox that receives the events as JSON POSTs; required when
   *     {@code enabled}
   * @param async whether the events are queued and delivered on a background executor (feature
   *     062), so the request thread never waits for the inbox; {@code false} when omitted, which
   *     keeps feature 044's synchronous delivery
   * @param maxAttempts the maximum number of delivery attempts of one event in the asynchronous
   *     mode (feature 062), counting the first try; 3 when omitted; ignored when {@code async} is
   *     false
   * @param backoffSeconds the delay between two delivery attempts of a failed event in the
   *     asynchronous mode (feature 062), in seconds; 1 when omitted; ignored when {@code async} is
   *     false
   */
  public record EventPublishingProperties(
      Boolean enabled, URI inboxUrl, Boolean async, Integer maxAttempts, Long backoffSeconds) {}

  /**
   * The background cache-refresh settings of a tenant (NFR-PERF-02, feature 048, phase 1, ADR
   * 0075): when {@code enabled}, a cached description stays fresh for {@code ttlSeconds} after it
   * was stored and the background refresher reloads it {@code refreshAheadSeconds} before that
   * expiry, so a request hits a fresh cache entry and never waits for the store. When a reload
   * fails, the stale entry may be served for up to {@code maxStaleSeconds} after the failure
   * (stale-if-error) and is dropped after; the failure is logged and metered. Since phase 2
   * (feature 056, ADR 0084) a failed reload is retried within the stale window: the next attempt is
   * delayed exponentially, with jitter, up to {@code maxBackoffSeconds}, and a successful reload
   * resets the backoff. All five settings may be omitted; the bootstrap applies the defaults
   * (disabled, 300 s time-to-live, 30 s refresh-ahead, 60 s stale-if-error, 60 s maximum backoff).
   * Validated when the bootstrap maps the properties to the web adapter's configuration.
   *
   * @param enabled whether the background refresh runs for this tenant; {@code false} when omitted
   * @param ttlSeconds how long a cached description stays fresh, in seconds; 300 when omitted
   * @param refreshAheadSeconds how long before the expiry the refresher reloads the entry, in
   *     seconds; 30 when omitted
   * @param maxStaleSeconds how long a stale entry may be served after a failed reload, in seconds;
   *     60 when omitted
   * @param maxBackoffSeconds the maximum delay between two refresh attempts of a failing entry, in
   *     seconds; 60 when omitted
   */
  public record CacheRefreshProperties(
      Boolean enabled,
      Long ttlSeconds,
      Long refreshAheadSeconds,
      Long maxStaleSeconds,
      Long maxBackoffSeconds) {}

  /**
   * The federated query editor settings of a tenant (FR-HTML-08, feature 052, phase 3, ADR 0025):
   * when {@code enabled}, the tenant serves an editor page at {@code /editor} — a SPARQL query
   * textarea and a results area, wired to Comunica for client-side federated querying over the
   * tenant's published sources, with the tenant's source list serialized into the page as JSON.
   * Comunica is loaded in the visitor's browser from a pinned CDN URL built from {@code
   * comunicaVersion}, unless {@code scriptUrl} overrides it (feature 055, phase 4, ADR 0083);
   * SPieGeL runs no federated query on the server. All settings may be omitted, in which case the
   * editor is disabled and the pinned default version applies.
   *
   * @param enabled whether the tenant serves the editor page; {@code false} when omitted
   * @param comunicaVersion the pinned Comunica release whose browser build the editor loads, e.g.
   *     {@code "5.2.0"}; the default pin when omitted
   * @param scriptUrl the self-hosting option (feature 055, phase 4): an absolute {@code https} URL
   *     of the Comunica browser build, served from the deployment's own host instead of the pinned
   *     CDN URL; {@code null} when omitted, which keeps the CDN behaviour of feature 052 exactly
   */
  public record QueryEditorProperties(Boolean enabled, String comunicaVersion, String scriptUrl) {}

  /**
   * The withdrawn-status settings of a tenant (FR-URI-09, feature 060, phase 2, ADR 0088): the
   * {@code status-predicates} whose presence on the described resource marks it as withdrawn or
   * ended — a dissolved organisation, a deprecated concept, a withdrawn designation — as prefixed
   * names expanded with the tenant's prefix map or as full IRIs, and the {@code
   * successor-predicate} that names its successor. Both may be omitted; the bootstrap applies the
   * shipped defaults ({@code owl:deprecated}, {@code adms:status}, {@code prov:invalidatedAtTime}
   * and {@code dct:isReplacedBy}). An empty {@code status-predicates} list disables the banner.
   * Validated when the bootstrap maps the properties to the web adapter's configuration.
   *
   * @param statusPredicates the status predicates; the shipped defaults when omitted or {@code
   *     null}, no banner when empty
   * @param successorPredicate the successor predicate; {@code dct:isReplacedBy} when omitted
   */
  public record WithdrawnStatusProperties(
      List<String> statusPredicates, String successorPredicate) {}
}
