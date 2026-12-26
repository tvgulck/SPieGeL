package be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

/**
 * One tenant as the web adapter matches it against incoming requests (ADR 0031, decision 6).
 *
 * @param id the tenant's name in the configuration
 * @param base the tenant's public address; every URL SPieGeL sends is formed from it
 * @param matchHost the host name that matches this tenant; {@code null} when matched by path only
 * @param matchPathPrefix the internal path prefix the reverse proxy forwards for this tenant,
 *     dropped before endpoint matching; {@code null} when matched by host only
 * @param endpoints the tenant's endpoints
 * @param jsonLdContext the path of the tenant's JSON-LD context on its own host, e.g. {@code
 *     /context/v1.jsonld}, referred to by the {@code @context} of its framed JSON-LD descriptions
 *     and by the {@code Link} header of their plain JSON variant (ADR 0017); {@code null} when the
 *     tenant configures none
 * @param largeProperties the tenant's large properties as prefixed names, e.g. {@code co:element}
 *     (ADR 0015, decision 4): only these properties are answered as a paged list on a document URI
 *     with {@code ?_property=...}; a description links to such a list with {@code hydra:view}
 * @param inverseProperties the tenant's inverse-able predicates as prefixed names, e.g. {@code
 *     skos:broader} (FR-HTML-05, feature 023): only these predicates are answered as a paged list
 *     of the resources that refer to the document's resource on a document URI with {@code
 *     ?_inverse=...}; any other predicate gets the 404 problem, and the HTML document page shows
 *     per declared predicate a bounded count and the link to its list; empty when the tenant
 *     declares none
 * @param pageSize the fixed number of members per page of the tenant's lists (ADR 0015, decision
 *     7); {@link #DEFAULT_PAGE_SIZE} when the tenant does not configure one
 * @param roleAccessLevels the tenant's role-to-access-level mapping (FR-AC-02): a caller's level is
 *     the highest level granted to any of their roles; empty when the tenant maps none
 * @param languages the tenant's language priority list for labels on HTML pages (FR-HTML-12), e.g.
 *     {@code [nl, en]}; the first is the default language. Empty when the tenant configures none,
 *     in which case the page language is {@code nl}
 * @param dataset the tenant's dataset metadata for the dataset description served at {@code
 *     /.well-known/void} (FR-META-01), the licence header and footer (FR-META-02) and the data
 *     version that flows into the description, the sitemap's {@code lastmod} and the description's
 *     entity tag (FR-META-01, FR-HTML-16, feature 025); {@code null} when the tenant configures
 *     none of it
 * @param examples the tenant's example SPARQL queries (FR-SPARQL-04), listed on the front page and
 *     the {@code /sparql} editor page and opened in the editor through their URL; empty when the
 *     tenant configures none
 * @param blocks the tenant's front-page content blocks (FR-HTML-09): each a configured query run at
 *     the public access level, shown on the {@code page} endpoint when non-empty; {@link
 *     #DEFAULT_BLOCKS} when the tenant configures none
 * @param sitemapQueries the tenant's sitemap entry-point queries (FR-HTML-16): each a configured
 *     query whose subjects are listed in {@code /sitemap.xml} by their document URI; {@link
 *     #DEFAULT_SITEMAP_QUERIES} when the tenant configures none
 * @param portalSource the source of the domain list of the tenant's {@code portal} endpoint
 *     (FR-HTML-08, feature 026): {@link #PORTAL_SOURCE_CONFIGURATION} (the tenant configuration),
 *     {@link #PORTAL_SOURCE_CATALOGUE} (the domains discovered from the umbrella tenant's own
 *     catalogue) or {@link #PORTAL_SOURCE_BOTH} (both, merged); {@link
 *     #PORTAL_SOURCE_CONFIGURATION} when the tenant configures none. Only read on the tenant that
 *     has the {@code portal} endpoint
 * @param portalQuery the query that discovers the domains from the umbrella tenant's default data
 *     source when {@code portalSource} is {@code catalogue} or {@code both} (FR-HTML-08, feature
 *     026): run once per boot at the public access level, bounded and cached like the front-page
 *     blocks; the first variable is the domain's subject, {@code ?title} and {@code ?description}
 *     its optional title and description; {@link #DEFAULT_PORTAL_QUERY} when the tenant configures
 *     none
 *     <p>Insertion position (feature 026): {@code portalSource} and {@code portalQuery} are
 *     appended after {@code sitemapQueries}, so the positional meaning of every existing component
 *     and of the convenience constructors is unchanged.
 * @param imageProperties the tenant's image properties as prefixed names, e.g. {@code
 *     foaf:depiction} (FR-HTML-14, feature 024): a value of one of these predicates is rendered as
 *     an {@code <img>} on the HTML pages instead of only a link; {@link #DEFAULT_IMAGE_PROPERTIES}
 *     when the tenant configures none. The prefixed names are expanded with the tenant's {@code
 *     prefixes} map; a property whose prefix is not configured matches nothing.
 * @param imageUrlTemplate the tenant's rendition URL template for images (FR-HTML-14), with the
 *     {@code {uri}} placeholder replaced by the URL-encoded image URI, e.g. a thumbnail service;
 *     {@code null} when the tenant configures none, in which case the image URI itself is the
 *     {@code src}
 * @param imageHosts the host names that serve the tenant's images (FR-HTML-14): they are added to
 *     the {@code img-src} directive of the Content-Security-Policy of the HTML pages, next to
 *     {@code 'self'}; empty when the tenant configures none
 *     <p>Insertion position (feature 024): the three image settings are <strong>appended after
 *     {@code portalQuery}</strong> (which feature 026 appended after {@code sitemapQueries}), not
 *     inserted among the earlier components. This record grew by appending (examples, blocks,
 *     sitemapQueries, portalSource/portalQuery), and inserting a component in the middle is what
 *     caused the semantic merge conflict of features 021/022/023: every existing positional
 *     argument keeps its meaning only when new components go last. The three belong together as the
 *     image-rendering group of FR-HTML-14.
 * @param labelSources the tenant's label sources for terms of external vocabularies (FR-HTML-11,
 *     feature 027, ADR 0021): reviewed extracts of external vocabularies as classpath resources,
 *     e.g. {@code vocabularies/dcterms.ttl}, consulted for a label after the description graph
 *     itself and before the fallback of a prefixed name or the full IRI; {@link LabelSources#EMPTY}
 *     when the tenant configures none. Vocabularies are never fetched from the web.
 *     <p>Insertion position (feature 027): {@code labelSources} is <strong>appended after {@code
 *     imageHosts}</strong> as one single component, so the positional meaning of every existing
 *     component and of the convenience constructors is unchanged.
 * @param layouts the tenant's page-layout rules (FR-HTML-03, feature 028): the first rule whose
 *     {@code type} matches an {@code rdf:type} of the described resource or whose {@code pattern}
 *     matches the resource URI selects the Thymeleaf template of the HTML page; when no rule
 *     matches, the default {@code description} template renders the page; {@link Layouts#EMPTY}
 *     when the tenant configures none
 *     <p>Insertion position (feature 028): {@code layouts} is <strong>appended after {@code
 *     labelSources}</strong> (which feature 027 appended after {@code imageHosts}) as ONE component
 *     (the {@link Layouts} group record), so every existing positional argument keeps its meaning.
 * @param hierarchy the tenant's thesaurus hierarchy settings (FR-HTML-05, feature 030): when
 *     enabled, the HTML document page of a {@code skos:ConceptScheme} shows the scheme's top
 *     concepts and their narrower descendants as a nested list of links, fetched with one bounded
 *     SPARQL query on the tenant's default data source at the public access level and cached per
 *     boot per resource; {@link Hierarchy#DEFAULT} (disabled) when the tenant configures none
 *     <p>Insertion position (feature 030): {@code hierarchy} is <strong>appended after {@code
 *     layouts}</strong> (which feature 028 appended after {@code labelSources}) as ONE component
 *     (the {@link Hierarchy} group record), so every existing positional argument keeps its
 *     meaning.
 * @param renderRules the tenant's data-dependent rendering rules (FR-HTML-06, feature 031): the
 *     first rule whose {@code datatype} matches the literal's datatype or whose {@code predicate}
 *     matches the statement's predicate selects how the literal is rendered on the HTML pages; when
 *     no rule matches, the literal's lexical form is shown. The shipped defaults (a {@code date}
 *     rule for {@code xsd:date} and {@code xsd:dateTime}, a {@code boolean} rule for {@code
 *     xsd:boolean}) stay active unless the tenant redeclares them, e.g. with renderer {@code
 *     default} to disable one; {@link RenderRules#EMPTY} when the tenant configures none
 *     <p>Insertion position (feature 031): {@code renderRules} is <strong>appended after {@code
 *     hierarchy}</strong> (which feature 030 appended after {@code layouts}) as ONE component (the
 *     {@link RenderRules} group record), so every existing positional argument keeps its meaning.
 * @param mapSettings the tenant's map settings (FR-HTML-07, feature 032, phase 1): the URL template
 *     of the map viewer that a geometry value links to, and the predicates whose literal values
 *     count as geometries; {@link MapSettings#EMPTY} when the tenant configures none, in which case
 *     pages render exactly as before
 *     <p>Insertion position (feature 032): {@code mapSettings} is <strong>appended after {@code
 *     renderRules}</strong> (which feature 031 appended after {@code hierarchy}, which feature 030
 *     appended after {@code layouts}) as ONE component (the {@link MapSettings} group record), so
 *     every existing positional argument keeps its meaning.
 * @param portalEntries the externally published domains added to the tenant's {@code portal}
 *     endpoint as configured entries (FR-HTML-08, feature 033): domains published by other services
 *     that are not tenants of this deployment, each with a {@code name}, an optional {@code
 *     description} and the {@code url} of the external domain's front page; listed on the portal
 *     page and in its {@code dcat:Catalog} next to the configured tenants and the discovered
 *     catalogue domains, in every source mode, merged by URI (an entry whose URI is already listed
 *     does not double it); {@link PortalEntries#EMPTY} when the tenant configures none. Only read
 *     on the tenant that has the {@code portal} endpoint
 *     <p>Insertion position (feature 033): {@code portalEntries} is <strong>appended after {@code
 *     mapSettings}</strong> (which feature 032 appended after {@code renderRules}) as ONE component
 *     (the {@link PortalEntries} group record), so every existing positional argument keeps its
 *     meaning.
 * @param distributions the tenant's distribution rules (FR-HTML-13, feature 036, ADR 0019): links
 *     to the other distributions of the same thing, e.g. its feature in an OGC API Features
 *     collection or a map viewer centred on it. Every rule whose {@code type} matches an {@code
 *     rdf:type} of the described resource or whose {@code pattern} matches the resource URI applies
 *     — all matching rules are shown, in configuration order, as an 'Also available as' section on
 *     the HTML document page; a rule with a {@code mediaType} also produces a {@code <link
 *     rel="alternate">} in the page's head and a {@code Link} header with {@code rel="alternate"}
 *     on the HTML response; {@link Distributions#EMPTY} when the tenant configures none
 *     <p>Insertion position (feature 036): {@code distributions} is <strong>appended after {@code
 *     portalEntries}</strong> (which feature 033 appended after {@code mapSettings}) as ONE
 *     component (the {@link Distributions} group record), so every existing positional argument
 *     keeps its meaning.
 * @param eventStream the tenant's event stream settings (FR-ES-01, feature 038, phase 2): the
 *     configured query that selects the domain's recent events (moves, removals, new versions) for
 *     an {@code events} endpoint, and the maximum number of events listed; {@link
 *     EventStream#DEFAULT} when the tenant configures none
 *     <p>Insertion position (feature 038): {@code eventStream} is <strong>appended after {@code
 *     distributions}</strong> (which feature 036 appended after {@code portalEntries}) as ONE
 *     component (the {@link EventStream} group record), so every existing positional argument keeps
 *     its meaning.
 * @param searchSettings the tenant's keyword-search settings (FR-SRCH-01, feature 035): the query
 *     template that runs the data source's own full-text index, with the {@code {query}}
 *     placeholder replaced by the escaped keyword, and the maximum number of results per search;
 *     {@link SearchSettings#DEFAULT} when the tenant configures none. Only read on the tenant that
 *     has the {@code search} endpoint
 *     <p>Insertion position (feature 035): {@code searchSettings} is <strong>appended after {@code
 *     eventStream}</strong> (which feature 038 appended after {@code distributions}, which feature
 *     036 appended after {@code portalEntries}) as ONE component (the {@link SearchSettings} group
 *     record), so every existing positional argument keeps its meaning.
 *     <p>Within the group record, feature 054 (FR-SRCH-02) appended {@code sources} and {@code
 *     maxMergedResults} after {@code maxResults}, so every existing positional argument of the
 *     group keeps its meaning too.
 * @param eventPublishing the tenant's event publishing settings (FR-ES-01, feature 044, phase 1
 *     write side; phase 2, feature 062, ADR 0090): whether the moves and removals that SPieGeL
 *     detects in the data are published to the domain's event stream, the inbox URL that receives
 *     them, and — since phase 2 — whether the delivery is asynchronous with bounded retry; {@link
 *     EventPublishing#DEFAULT} (disabled) when the tenant configures none
 *     <p>Insertion position (feature 044): {@code eventPublishing} is <strong>appended after {@code
 *     searchSettings}</strong> (which feature 035 appended after {@code eventStream}) as ONE
 *     component (the {@link EventPublishing} group record), so every existing positional argument
 *     keeps its meaning.
 * @param cacheRefresh the tenant's background cache-refresh settings (NFR-PERF-02, feature 048,
 *     phase 1, ADR 0075): when enabled, cached descriptions expire {@code ttlSeconds} after they
 *     were stored and a background refresher reloads them {@code refreshAheadSeconds} before that
 *     expiry, so a request never waits for the store; when a reload fails, the stale entry may be
 *     served up to {@code maxStaleSeconds} (stale-if-error) and is dropped after; {@link
 *     CacheRefresh#DEFAULT} (disabled) when the tenant configures none, in which case the cache
 *     behaves exactly as before feature 048
 *     <p>Insertion position (feature 048): {@code cacheRefresh} is <strong>appended after {@code
 *     eventPublishing}</strong> (which feature 044 appended after {@code searchSettings}) as ONE
 *     component (the {@link CacheRefresh} group record), so every existing positional argument
 *     keeps its meaning.
 * @param queryEditor the tenant's federated query editor settings (FR-HTML-08, feature 052, phase
 *     3, ADR 0025): when {@code enabled}, the tenant serves an editor page at {@code /editor} with
 *     a SPARQL query textarea and a results area, wired to Comunica for client-side federated
 *     querying over the tenant's published sources; {@link QueryEditor#DEFAULT} (disabled) when the
 *     tenant configures none, in which case the tenant answers 404 on {@code /editor}, exactly as
 *     before
 *     <p>Insertion position (feature 052): {@code queryEditor} is <strong>appended after {@code
 *     cacheRefresh}</strong> (which feature 048 appended after {@code eventPublishing}) as ONE
 *     component (the {@link QueryEditor} group record), so every existing positional argument keeps
 *     its meaning.
 * @param withdrawnStatus the tenant's withdrawn-status settings (FR-URI-09, feature 060, phase 2,
 *     ADR 0088): the predicates whose presence on the described resource marks it as withdrawn or
 *     ended — a dissolved organisation, a deprecated concept, a withdrawn designation — and the
 *     predicate that names its successor. When a status triple is present, the HTML document page
 *     shows a status banner at the top with the status value and, when a successor exists, a link
 *     to it; the RDF answers keep the status and successor triples from the store untouched. {@link
 *     WithdrawnStatus#DEFAULT} (the shipped defaults {@code owl:deprecated}, {@code adms:status},
 *     {@code prov:invalidatedAtTime} and {@code dct:isReplacedBy}) when the tenant configures none,
 *     in which case pages without a status triple render byte-identical to before feature 060
 *     <p>Insertion position (feature 060): {@code withdrawnStatus} is <strong>appended after {@code
 *     queryEditor}</strong> (which feature 052 appended after {@code cacheRefresh}) as ONE
 *     component (the {@link WithdrawnStatus} group record), so every existing positional argument
 *     keeps its meaning.
 * @param licencePerLevel the tenant's per-access-level licence overrides (FR-META-02, feature 092,
 *     ADR 0120): access-level name to licence IRI, resolved per request by {@link
 *     #licenceFor(String)}; empty when the tenant configures none, in which case every caller sees
 *     the tenant default exactly as before feature 092
 *     <p>Insertion position (feature 092): {@code licencePerLevel} is <strong>appended after {@code
 *     withdrawnStatus}</strong> (which feature 060 appended after {@code queryEditor}) as ONE
 *     component, so every existing positional argument keeps its meaning.
 */
public record TenantConfiguration(
    String id,
    URI base,
    String matchHost,
    String matchPathPrefix,
    List<EndpointConfiguration> endpoints,
    String jsonLdContext,
    List<String> largeProperties,
    List<String> inverseProperties,
    int pageSize,
    java.util.Map<String, String> prefixes,
    DatasetMetadata dataset,
    String defaultDataSource,
    java.util.Map<String, String> roleAccessLevels,
    List<String> languages,
    List<ExampleQuery> examples,
    List<Block> blocks,
    List<Block> sitemapQueries,
    String portalSource,
    String portalQuery,
    List<String> imageProperties,
    String imageUrlTemplate,
    List<String> imageHosts,
    LabelSources labelSources,
    Layouts layouts,
    Hierarchy hierarchy,
    RenderRules renderRules,
    MapSettings mapSettings,
    PortalEntries portalEntries,
    Distributions distributions,
    EventStream eventStream,
    SearchSettings searchSettings,
    EventPublishing eventPublishing,
    CacheRefresh cacheRefresh,
    QueryEditor queryEditor,
    WithdrawnStatus withdrawnStatus,
    java.util.Map<String, URI> licencePerLevel) {

  /**
   * The dataset metadata of a tenant: the fixed facts of its dataset description at {@code
   * /.well-known/void} (FR-META-01) and of its licence references (FR-META-02). Every field may be
   * {@code null}; the dataset description omits what is absent.
   *
   * <p>The insertion position of the data version (feature 025) is deliberate: {@code version} and
   * {@code releaseDate} sit with the other <em>configured</em> facts (title, description,
   * publisher, licence), directly after {@code licence}, and before {@code sparqlEndpoint}, which
   * is the one <em>derived</em> fact (the access point of the tenant's default data source, mapped
   * by the bootstrap) and therefore stays last. Call sites of the canonical constructor pass {@code
   * null, null} between {@code licence} and {@code sparqlEndpoint} when they configure no data
   * version.
   *
   * <p>Insertion position (feature 029): {@code accessPoints} is <strong>appended after {@code
   * sparqlEndpoint}</strong>, not inserted among the earlier components, so every existing
   * positional argument keeps its meaning. Call sites of the canonical constructor pass {@code
   * null} (or {@code List.of()}) as the last argument when they configure no access points.
   *
   * @param version the version of the tenant's data, e.g. {@code "2026.01"} (FR-META-01): published
   *     as {@code pav:version} on the dataset resource and part of the description's weak entity
   *     tag, so a new data version changes the tag
   * @param releaseDate the ISO release date of the tenant's data (FR-META-01, FR-HTML-16):
   *     published as {@code pav:createdOn} on the dataset resource and used as the {@code lastmod}
   *     of every sitemap entry, which falls back to the compute date when absent
   * @param accessPoints the tenant's event streams and dumps (FR-ES-01, FR-META-01, feature 029,
   *     ADR 0023): each published in the dataset description as a {@code dcat:DataService} linked
   *     from the dataset via {@code dcat:accessService}, next to the SPARQL endpoint service; empty
   *     when the tenant configures none
   */
  public record DatasetMetadata(
      String title,
      String description,
      URI publisher,
      URI licence,
      String version,
      LocalDate releaseDate,
      URI sparqlEndpoint,
      List<AccessPoint> accessPoints) {

    public DatasetMetadata {
      accessPoints = accessPoints == null ? List.of() : List.copyOf(accessPoints);
    }

    /**
     * One access point of the tenant's dataset (FR-ES-01, FR-META-01, feature 029, ADR 0023): an
     * event stream or a dump, published in the dataset description as a {@code dcat:DataService}
     * with the name as {@code dct:title}, the endpoint URL as {@code dcat:endpointURL} and, when
     * given, the media type as {@code dcat:mediaType}.
     *
     * @param name the human-readable name of the access point, e.g. {@code "Event stream"}
     * @param endpointUrl the URL of the access point, as an IRI
     * @param mediaType the media type of the access point, e.g. {@code "application/ld+json"};
     *     {@code null} when the tenant configures none
     */
    public record AccessPoint(String name, URI endpointUrl, String mediaType) {}
  }

  /**
   * One example SPARQL query of a tenant (FR-SPARQL-04): an {@code .rq} file under version control,
   * loaded into {@code query}, with a plain-language {@code description} and shown under {@code
   * name} on the front page and the {@code /sparql} page.
   */
  public record ExampleQuery(String name, String description, String query) {}

  /**
   * One content block of the tenant's front page (FR-HTML-09): a configured query whose result rows
   * are listed as links (the first variable is the linked subject, {@code ?label} its label), at
   * most {@code limit} entries, run at the public access level and cached for the boot.
   */
  public record Block(String name, String query, int limit) {}

  /**
   * The label sources of a tenant (FR-HTML-11, feature 027, ADR 0021): reviewed extracts of
   * external vocabularies as classpath resources, e.g. {@code vocabularies/dcterms.ttl}. An extract
   * holds per term its labels ({@code rdfs:label}, {@code skos:prefLabel}, {@code dct:title}); the
   * extracts are parsed once at handler construction and cached, and nothing is ever fetched from
   * the web while a request is handled (NFR-SEC-06).
   *
   * @param files the classpath resources of the vocabulary extracts, consulted in order
   * @param crossDomainFiles the classpath resources of the cross-domain extracts (feature 094, spec
   *     094, ADR 0122): reviewed extracts of labels of resources of OTHER domains, produced ahead
   *     of time by the extraction tool in {@code spiegel-tools}. This is an EXPLICIT, separate
   *     component — not a path convention — so that only these files join the configuration version
   *     and the entity tags (AC-2.5); vocabulary extracts and tenants without cross-domain extracts
   *     keep their exact legacy versions, tags and pages (AC-3.1). Both groups are consumed by
   *     {@code VocabularyLabels}: the vocabulary extracts first, then the cross-domain extracts,
   *     each in configured order (ADR 0122, decision 1: their namespaces are disjoint, so the
   *     relative order of the two groups is immaterial; within a group the configured order decides
   *     label priority).
   *     <p>Insertion position (feature 094, AC-2.5 amendment approved by the product owner): {@code
   *     crossDomainFiles} is <strong>appended after {@code files}</strong> as one single component,
   *     per the insertion-position rule of ADR 0054, decision 5 and ADR 0122, decision 1, so every
   *     existing positional argument keeps its meaning.
   */
  public record LabelSources(List<String> files, List<String> crossDomainFiles) {

    /** No label sources configured. */
    public static final LabelSources EMPTY = new LabelSources(List.of(), List.of());

    public LabelSources {
      files = files == null ? List.of() : List.copyOf(files);
      crossDomainFiles = crossDomainFiles == null ? List.of() : List.copyOf(crossDomainFiles);
    }

    /**
     * Constructor with only vocabulary extracts (the signature before {@code crossDomainFiles} was
     * appended).
     */
    public LabelSources(List<String> files) {
      this(files, List.of());
    }
  }

  /**
   * The page-layout rules of a tenant (FR-HTML-03, feature 028), evaluated in order on the HTML
   * document page: the first matching rule selects its {@code template}; when no rule matches, the
   * default {@code description} template renders the page.
   */
  public record Layouts(List<LayoutRule> rules) {

    /** The layout rules of a tenant that configures none: every page uses the default template. */
    public static final Layouts EMPTY = new Layouts(List.of());

    public Layouts {
      rules = rules == null ? List.of() : List.copyOf(rules);
    }
  }

  /**
   * One page-layout rule (FR-HTML-03, feature 028): a {@code template} (a Thymeleaf template name,
   * e.g. {@code description-compact}) and exactly one selector — either a {@code type} (a full IRI
   * or a prefixed name expanded with the tenant's prefix map, matched against the {@code rdf:type}s
   * of the described resource) or a {@code pattern} (a Java regex that must match the entire
   * resource URI). A rule whose type's prefix is not configured matches nothing — a
   * misconfiguration the page must not fail on, as with the image properties of FR-HTML-14.
   */
  public record LayoutRule(String template, String type, String pattern) {

    public LayoutRule {
      if (template == null || template.isBlank()) {
        throw new IllegalArgumentException("A layout rule needs a template");
      }
      type = type == null || type.isBlank() ? null : type;
      pattern = pattern == null || pattern.isBlank() ? null : pattern;
      if ((type == null) == (pattern == null)) {
        throw new IllegalArgumentException(
            "A layout rule needs exactly one of type or pattern: " + template);
      }
      if (pattern != null) {
        try {
          java.util.regex.Pattern.compile(pattern);
        } catch (java.util.regex.PatternSyntaxException invalid) {
          throw new IllegalArgumentException(
              "A layout rule's pattern is not a valid regex: " + pattern, invalid);
        }
      }
    }
  }

  /**
   * The thesaurus hierarchy settings of a tenant (FR-HTML-05, feature 030): when {@code enabled},
   * the HTML document page of a {@code skos:ConceptScheme} shows a hierarchy section — the top
   * concepts ({@code skos:topConceptOf} or narrower roots) and their narrower descendants up to
   * {@code maxDepth}, bounded by {@code maxNodes} — each entry a link labelled by its label. The
   * hierarchy is fetched with one bounded SPARQL query on the tenant's default data source at the
   * public access level, policy-checked like any query, and cached per boot per resource; without a
   * data source, when disabled, or when the query fails, the page is unchanged. RDF answers are
   * never affected.
   *
   * @param enabled whether the hierarchy section is shown on concept scheme pages
   * @param maxDepth the maximum depth of the narrower descendants below the top concepts, between 1
   *     and 10; {@link #DEFAULT_MAX_DEPTH} when the tenant configures none
   * @param maxNodes the maximum number of nodes the hierarchy query may return, between 1 and
   *     10000; {@link #DEFAULT_MAX_NODES} when the tenant configures none
   */
  public record Hierarchy(boolean enabled, int maxDepth, int maxNodes) {

    /** The default maximum depth of the hierarchy (feature 030). */
    public static final int DEFAULT_MAX_DEPTH = 3;

    /** The default maximum number of hierarchy nodes (feature 030). */
    public static final int DEFAULT_MAX_NODES = 100;

    /** The hierarchy settings of a tenant that configures none: the section is disabled. */
    public static final Hierarchy DEFAULT =
        new Hierarchy(false, DEFAULT_MAX_DEPTH, DEFAULT_MAX_NODES);

    public Hierarchy {
      if (maxDepth < 1 || maxDepth > 10) {
        throw new IllegalArgumentException(
            "hierarchy maxDepth must be between 1 and 10: " + maxDepth);
      }
      if (maxNodes < 1 || maxNodes > 10000) {
        throw new IllegalArgumentException(
            "hierarchy maxNodes must be between 1 and 10000: " + maxNodes);
      }
    }
  }

  /**
   * The data-dependent rendering rules of a tenant (FR-HTML-06, feature 031), evaluated in order
   * when a literal value is rendered on the HTML pages: the first rule whose {@code datatype}
   * matches the literal's datatype or whose {@code predicate} matches the statement's predicate
   * selects the renderer; when no rule matches, the literal's lexical form is shown, as before. The
   * shipped defaults stay active unless the tenant redeclares them.
   */
  public record RenderRules(List<RenderRule> rules) {

    /** The rendering rules of a tenant that configures none: only the shipped defaults apply. */
    public static final RenderRules EMPTY = new RenderRules(List.of());

    public RenderRules {
      rules = rules == null ? List.of() : List.copyOf(rules);
    }
  }

  /**
   * One data-dependent rendering rule (FR-HTML-06, feature 031): a {@code renderer} kind and
   * exactly one selector — either a {@code datatype} (a full IRI or a prefixed name expanded with
   * the tenant's prefix map, matched against the literal's datatype) or a {@code predicate} (a full
   * IRI or a prefixed name, matched against the statement's predicate). The supported renderer
   * kinds of phase 1 are {@link #RENDERER_DATE} (an {@code xsd:date} or {@code xsd:dateTime}
   * literal as an ISO date only, {@code yyyy-MM-dd}), {@link #RENDERER_BOOLEAN} (an {@code
   * xsd:boolean} literal as {@code yes}/{@code no} instead of {@code true}/{@code false}) and
   * {@link #RENDERER_DEFAULT} (the lexical form, as before — this is how a tenant disables a
   * shipped default rule by redeclaring it). A rule whose selector's prefix is not configured
   * matches nothing — a misconfiguration the page must not fail on, as with the image properties of
   * FR-HTML-14.
   */
  public record RenderRule(String datatype, String predicate, String renderer) {

    /** Renderer kind: the literal's lexical form, as before feature 031. */
    public static final String RENDERER_DEFAULT = "default";

    /**
     * Renderer kind: an ISO date only ({@code yyyy-MM-dd}) for {@code xsd:date}/{@code
     * xsd:dateTime} literals.
     */
    public static final String RENDERER_DATE = "date";

    /** Renderer kind: {@code yes}/{@code no} for {@code xsd:boolean} literals. */
    public static final String RENDERER_BOOLEAN = "boolean";

    public RenderRule {
      datatype = datatype == null || datatype.isBlank() ? null : datatype;
      predicate = predicate == null || predicate.isBlank() ? null : predicate;
      if ((datatype == null) == (predicate == null)) {
        throw new IllegalArgumentException(
            "A render rule needs exactly one of datatype or predicate: " + renderer);
      }
      if (renderer == null
          || (!renderer.equals(RENDERER_DEFAULT)
              && !renderer.equals(RENDERER_DATE)
              && !renderer.equals(RENDERER_BOOLEAN))) {
        throw new IllegalArgumentException(
            "A render rule's renderer must be "
                + RENDERER_DEFAULT
                + ", "
                + RENDERER_DATE
                + " or "
                + RENDERER_BOOLEAN
                + ": "
                + renderer);
      }
    }
  }

  /**
   * The map settings of a tenant (FR-HTML-07, feature 032, phase 1; FR-HTML-06, feature 053, phase
   * 1): a server-written link to an external map viewer next to a geometry value on the HTML pages,
   * and — when {@code interactiveEnabled} — an interactive map island on the HTML document page of
   * a resource that carries a geometry value, next to that link.
   *
   * @param viewerUrlTemplate the URL template of the map viewer, with the {@code {uri}} placeholder
   *     replaced by the subject URI of the described resource and the {@code {wkt}} placeholder
   *     replaced by the URL-encoded lexical form of the geometry literal, e.g. {@code
   *     https://viewer.example.org/map?uri={uri}&wkt={wkt}}; {@code null} when the tenant
   *     configures none, in which case no map link is shown and pages render exactly as before. The
   *     {@code {uri}} placeholder is filled in as-is, so the template may use it in a path as well
   *     as in a query parameter; {@code {wkt}} is always URL-encoded, because WKT holds spaces and
   *     parentheses
   * @param geometryPredicates the predicates whose literal values count as geometries, as prefixed
   *     names expanded with the tenant's prefix map, e.g. {@code geo:hasGeometry}; empty when the
   *     tenant configures none. A literal value also counts as a geometry when its datatype is
   *     {@code <http://www.opengis.net/ont/geosparql#wktLiteral>}, whatever its predicate. A
   *     predicate whose prefix is not configured matches nothing — a misconfiguration the page must
   *     not fail on, as with the image properties of FR-HTML-14
   * @param tileHost the host that serves the map tiles of the interactive map, as a CSP host source
   *     with its scheme, e.g. {@code https://tile.openstreetmap.org}; the wiring script requests
   *     tiles at {@code <tileHost>/{z}/{x}/{y}.png} and the host is added to the page's {@code
   *     img-src} only on pages that carry the map island; {@code null} when the tenant configures
   *     none, in which case the map renders the geometry without a tile layer
   * @param libraryUrl the pinned URL of the browser map library (a Leaflet build) that the map
   *     island loads in the visitor's browser; defaults to {@link #DEFAULT_LIBRARY_URL} when the
   *     tenant configures none. Must be a pinned {@code https} URL — a moving target such as {@code
   *     latest} fails the boot, like the invalid version of ADR 0079. The map needs network access
   *     to this host and does not work offline; the page stays fully readable without it
   * @param interactiveEnabled whether the HTML document page of a resource that carries a geometry
   *     value shows an interactive map island next to the map viewer link (FR-HTML-06, feature 053,
   *     phase 1); {@code false} when the tenant configures none, in which case pages render exactly
   *     as before feature 053
   * @param stylesheetUrl the pinned URL of the map library's stylesheet (the Leaflet CSS) that the
   *     map island loads in the visitor's browser; defaults to {@link #DEFAULT_STYLESHEET_URL} when
   *     the tenant configures none. Must be a pinned {@code https} URL — a moving target such as
   *     {@code latest} fails the boot, like the library URL. The stylesheet positions the tiles and
   *     the markers, and Leaflet resolves its marker images relative to the CSS URL, so the
   *     stylesheet host joins the page's {@code style-src} and {@code img-src} on island pages
   *     only; the map needs network access to this host and does not work offline
   *     <p>Insertion position (feature 053): {@code tileHost}, {@code libraryUrl} and {@code
   *     interactiveEnabled} are <strong>appended at the END</strong> of the {@link MapSettings}
   *     group record (after {@code geometryPredicates}), so every existing positional argument
   *     keeps its meaning.
   *     <p>Insertion position (feature 053 amendment, 2026-12-24): {@code stylesheetUrl} is
   *     <strong>appended after {@code interactiveEnabled}</strong> as the LAST component, so every
   *     existing positional argument keeps its meaning.
   */
  public record MapSettings(
      String viewerUrlTemplate,
      List<String> geometryPredicates,
      String tileHost,
      String libraryUrl,
      boolean interactiveEnabled,
      String stylesheetUrl) {

    /**
     * The pinned browser map library of feature 053 (phase 1): Leaflet 1.9.4, loaded from the unpkg
     * CDN. Phase 1 loads the pinned build from a third-party host rather than serving it from
     * SPieGeL's own host: the map needs network access to that host and does not work offline;
     * serving the pinned file from SPieGeL's own host is a later phase (the deviation and its
     * offline limitation follow ADR 0079).
     */
    public static final String DEFAULT_LIBRARY_URL =
        "https://unpkg.com/leaflet@1.9.4/dist/leaflet.js";

    /**
     * The pinned stylesheet of the map library (feature 053 amendment, 2026-12-24): the Leaflet
     * 1.9.4 CSS, loaded from the same unpkg CDN as the library. Without it the island loads no
     * external CSS: the tiles lose their absolute positioning and the default marker pin does not
     * render, because Leaflet detects its marker-image path from the stylesheet. Like the library,
     * it is loaded from a third-party host rather than served from SPieGeL's own host.
     */
    public static final String DEFAULT_STYLESHEET_URL =
        "https://unpkg.com/leaflet@1.9.4/dist/leaflet.css";

    /**
     * No map settings configured: geometry values render as today, without a map link and without
     * an interactive map.
     */
    public static final MapSettings EMPTY =
        new MapSettings(null, List.of(), null, null, false, null);

    public MapSettings {
      viewerUrlTemplate =
          viewerUrlTemplate == null || viewerUrlTemplate.isBlank() ? null : viewerUrlTemplate;
      geometryPredicates = geometryPredicates == null ? List.of() : List.copyOf(geometryPredicates);
      tileHost = tileHost == null || tileHost.isBlank() ? null : tileHost.trim();
      if (libraryUrl == null || libraryUrl.isBlank()) {
        libraryUrl = DEFAULT_LIBRARY_URL;
      }
      if (!isPinnedHttpsUrl(libraryUrl)) {
        throw new IllegalArgumentException(
            "mapSettings libraryUrl must be a pinned https URL such as "
                + DEFAULT_LIBRARY_URL
                + ": "
                + libraryUrl);
      }
      if (stylesheetUrl == null || stylesheetUrl.isBlank()) {
        stylesheetUrl = DEFAULT_STYLESHEET_URL;
      }
      if (!isPinnedHttpsUrl(stylesheetUrl)) {
        throw new IllegalArgumentException(
            "mapSettings stylesheetUrl must be a pinned https URL such as "
                + DEFAULT_STYLESHEET_URL
                + ": "
                + stylesheetUrl);
      }
    }

    /**
     * Whether a library URL is a pinned {@code https} URL: an absolute https URL with a host, and
     * not a moving target such as {@code latest} — an update of the pin is a deliberate
     * configuration change, like any other dependency (ADR 0079).
     *
     * <p>Approved reading (product decision, 2026-12-25, ADR 0081 amendment of 2026-12-25): this
     * operational pin contract IS the approved meaning of "pinned" — a deliberately configured
     * absolute {@code https} URL with a host, excluding moving {@code latest}, non-https and
     * malformed URLs. The operator is responsible for choosing an immutable or explicitly
     * version-fixed artifact; an unversioned URL such as {@code
     * https://unpkg.com/leaflet/dist/leaflet.js} is allowed under this contract, and existing
     * unversioned https configurations remain valid. No version grammar (semver, {@code @version}
     * segment, query pin, host rule) is imposed.
     */
    private static boolean isPinnedHttpsUrl(String url) {
      if (url.contains("latest")) {
        return false;
      }
      try {
        URI uri = URI.create(url);
        return "https".equals(uri.getScheme()) && uri.getHost() != null;
      } catch (IllegalArgumentException exception) {
        return false;
      }
    }
  }

  /**
   * The externally published domains of a tenant (FR-HTML-08, feature 033): domains published by
   * other services — not tenants of this deployment — that are added to the tenant's {@code portal}
   * endpoint as configured entries. They are listed on the portal page and in its {@code
   * dcat:Catalog} next to the configured tenants and the discovered catalogue domains, in every
   * source mode, merged by URI like the other domains.
   *
   * @param entries the configured entries, in configuration order
   */
  public record PortalEntries(List<PortalEntry> entries) {

    /** No external portal entries configured. */
    public static final PortalEntries EMPTY = new PortalEntries(List.of());

    public PortalEntries {
      entries = entries == null ? List.of() : List.copyOf(entries);
    }
  }

  /**
   * One externally published domain as a configured portal entry (FR-HTML-08, feature 033): the
   * domain's {@code name}, an optional short {@code description} and the {@code url} of its front
   * page. An entry whose {@code url} is already listed (a configured tenant or a discovered
   * catalogue domain) does not double that domain: the existing entry wins.
   *
   * @param name the human-readable name of the external domain
   * @param description the short description of the external domain; {@code null} when the tenant
   *     configures none
   * @param url the URL of the external domain's front page
   */
  public record PortalEntry(String name, String description, URI url) {

    public PortalEntry {
      if (name == null || name.isBlank()) {
        throw new IllegalArgumentException("A portal entry needs a name");
      }
      if (url == null) {
        throw new IllegalArgumentException("A portal entry needs a url: " + name);
      }
      description = description == null || description.isBlank() ? null : description;
    }
  }

  /**
   * The distribution rules of a tenant (FR-HTML-13, feature 036, ADR 0019): links to the other
   * distributions of the same thing — its feature in an OGC API Features collection or WFS layer, a
   * map viewer centred on it — shown as an 'Also available as' section on the HTML document page.
   * Every matching rule applies, in configuration order; unlike the layout rules of feature 028,
   * the first match does not win alone.
   *
   * @param rules the configured rules, evaluated in configuration order
   */
  public record Distributions(List<DistributionRule> rules) {

    /** No distribution rules configured: pages render exactly as before. */
    public static final Distributions EMPTY = new Distributions(List.of());

    public Distributions {
      rules = rules == null ? List.of() : List.copyOf(rules);
    }
  }

  /**
   * One distribution rule (FR-HTML-13, feature 036): a {@code label} for the link, a {@code
   * urlTemplate} with the {@code {uri}} placeholder replaced by the described resource's URI as-is
   * (so the template may use it in a path as well as in a query parameter), an optional {@code
   * mediaType} and exactly one selector — either a {@code type} (a full IRI or a prefixed name
   * expanded with the tenant's prefix map, matched against the {@code rdf:type}s of the described
   * resource) or a {@code pattern} (a Java regex that must match the entire resource URI). A rule
   * with a {@code mediaType} also produces a {@code <link rel="alternate">} in the page's head and
   * a {@code Link} header with {@code rel="alternate"} on the HTML response, so machines find the
   * distribution too (ADR 0019). A rule whose type's prefix is not configured matches nothing — a
   * misconfiguration the page must not fail on, as with the layout rules of FR-HTML-03.
   *
   * @param label the human-readable label of the link, e.g. {@code "OGC API Features"}
   * @param urlTemplate the URL template of the distribution, with the {@code {uri}} placeholder
   *     replaced by the resource URI
   * @param mediaType the media type of the distribution, e.g. {@code "application/geo+json"};
   *     {@code null} when the distribution has none, in which case the rule only shows in the
   *     page's 'Also available as' section
   * @param type the selector type: a full IRI or a prefixed name matched against the resource's
   *     {@code rdf:type}s; {@code null} when the rule selects by {@code pattern}
   * @param pattern the selector regex, matched against the entire resource URI; {@code null} when
   *     the rule selects by {@code type}
   */
  public record DistributionRule(
      String label, String urlTemplate, String mediaType, String type, String pattern) {

    public DistributionRule {
      if (label == null || label.isBlank()) {
        throw new IllegalArgumentException("A distribution rule needs a label");
      }
      if (urlTemplate == null || urlTemplate.isBlank()) {
        throw new IllegalArgumentException("A distribution rule needs a url-template: " + label);
      }
      mediaType = mediaType == null || mediaType.isBlank() ? null : mediaType;
      type = type == null || type.isBlank() ? null : type;
      pattern = pattern == null || pattern.isBlank() ? null : pattern;
      if ((type == null) == (pattern == null)) {
        throw new IllegalArgumentException(
            "A distribution rule needs exactly one of type or pattern: " + label);
      }
      if (pattern != null) {
        try {
          java.util.regex.Pattern.compile(pattern);
        } catch (java.util.regex.PatternSyntaxException invalid) {
          throw new IllegalArgumentException(
              "A distribution rule's pattern is not a valid regex: " + pattern, invalid);
        }
      }
    }
  }

  /**
   * The event stream settings of a tenant (FR-ES-01, feature 038, phase 2, ADR 0023): the query
   * that selects the domain's recent events — moves, removals, new versions — for an {@code events}
   * endpoint, and the maximum number of events listed. The query runs at the public access level on
   * the endpoint's data source, policy-checked like any query, bounded by {@code maxEvents} and
   * cached per boot.
   *
   * <p>The query is a SELECT whose first variable is the affected resource; the optional {@code
   * ?date} is the event's date and the optional {@code ?type} its type (a literal such as {@code
   * "move"}, {@code "removal"} or {@code "new-version"}). The shipped default selects the resources
   * that carry a move marker ({@code dct:isReplacedBy}) or a removal marker ({@code
   * spiegel:removed}, FR-URI-11), most recent first; a tenant extends it with a branch for new
   * versions, e.g. through {@code dct:isVersionOf}.
   *
   * @param query the SPARQL SELECT query that selects the recent events; {@link #DEFAULT_QUERY}
   *     when {@code null} or blank
   * @param maxEvents the maximum number of events listed, between 1 and 10000; {@link
   *     #DEFAULT_MAX_EVENTS} when the tenant configures none
   */
  public record EventStream(String query, int maxEvents) {

    /** The default maximum number of events listed (feature 038). */
    public static final int DEFAULT_MAX_EVENTS = 50;

    /** The largest number of events a tenant may configure (feature 038). */
    public static final int MAX_EVENTS_LIMIT = 10000;

    /**
     * The shipped default event query (FR-URI-11, feature 038): the resources with a move marker
     * ({@code dct:isReplacedBy}, dated by their {@code dct:modified}) or a removal marker ({@code
     * spiegel:removed}, which carries its own timestamp), most recent first.
     */
    public static final String DEFAULT_QUERY =
        "SELECT ?s ?date ?type WHERE {"
            + " { ?s <http://purl.org/dc/terms/isReplacedBy> ?replacement ."
            + " BIND(\"move\" AS ?type)"
            + " OPTIONAL { ?s <http://purl.org/dc/terms/modified> ?date } }"
            + " UNION"
            + " { ?s <https://w3id.org/spiegel/ns/removed> ?date ."
            + " BIND(\"removal\" AS ?type) } }"
            + " ORDER BY DESC(?date)";

    /** The event stream settings of a tenant that configures none. */
    public static final EventStream DEFAULT = new EventStream(DEFAULT_QUERY, DEFAULT_MAX_EVENTS);

    public EventStream {
      query = query == null || query.isBlank() ? DEFAULT_QUERY : query;
      if (maxEvents < 1 || maxEvents > MAX_EVENTS_LIMIT) {
        throw new IllegalArgumentException(
            "eventStream maxEvents must be between 1 and " + MAX_EVENTS_LIMIT + ": " + maxEvents);
      }
    }
  }

  /**
   * The keyword-search settings of a tenant (FR-SRCH-01, feature 035; FR-SRCH-02, feature 054): the
   * query template that runs the data source's own full-text index behind the {@code SearchPort},
   * and the maximum number of results per search. The template holds a {@code {query}} placeholder
   * — inside a double-quoted string literal, so the template still parses as SPARQL and the adapter
   * can escape the caller's keyword into it — replaced by the escaped keyword at search time. The
   * shipped default uses the Virtuoso full-text predicate {@code bif:contains} on {@code
   * rdfs:label}; another store configures its own template. The template's first result variable is
   * the matching subject, {@code ?label} its optional label, like the front-page blocks
   * (FR-HTML-09).
   *
   * <p>When {@code sources} names several data sources (FR-SRCH-02, feature 054, ADR 0082), one
   * search request queries all of them through their own {@code SearchPort} and merges the hits —
   * deduplicated by resource IRI, in source order, at most {@code maxMergedResults} — instead of
   * only the endpoint's data source; a source that fails or times out is skipped, metered and
   * logged. With an empty {@code sources} list the behaviour is exactly feature 035's.
   *
   * @param queryTemplate the search query template with the {@code {query}} placeholder; {@link
   *     #DEFAULT_QUERY_TEMPLATE} when the tenant configures none
   * @param maxResults the maximum number of results per search, between 1 and 10000; {@link
   *     #DEFAULT_MAX_RESULTS} when the tenant configures none. In cross-source search (feature 054)
   *     it is also each source's own ceiling on the hits it contributes
   * @param sources the names of the data sources one search request queries and merges (FR-SRCH-02,
   *     feature 054); empty — the default — keeps the single-source behaviour of feature 035
   * @param maxMergedResults the maximum number of merged hits of a cross-source search, between 1
   *     and 10000 (feature 054); {@link #DEFAULT_MAX_MERGED_RESULTS} when the tenant configures
   *     none, which preserves the single-source ceiling
   */
  public record SearchSettings(
      String queryTemplate, int maxResults, List<String> sources, int maxMergedResults) {

    /**
     * The default search query template (FR-SRCH-01, feature 035): the resources whose {@code
     * rdfs:label} matches the keyword through the Virtuoso full-text predicate {@code
     * bif:contains}.
     */
    public static final String DEFAULT_QUERY_TEMPLATE =
        "SELECT ?s ?label WHERE { ?s <http://www.w3.org/2000/01/rdf-schema#label> ?label . ?label"
            + " <http://www.openlinksw.com/schemas/bif#contains> \"'{query}'\" } ORDER BY ?s";

    /** The default maximum number of search results (feature 035). */
    public static final int DEFAULT_MAX_RESULTS = 50;

    /**
     * The default maximum number of merged hits of a cross-source search (feature 054): the same
     * ceiling as the single-source default, so the bound preserves today's behaviour.
     */
    public static final int DEFAULT_MAX_MERGED_RESULTS = DEFAULT_MAX_RESULTS;

    /** The search settings of a tenant that configures none. */
    public static final SearchSettings DEFAULT =
        new SearchSettings(
            DEFAULT_QUERY_TEMPLATE, DEFAULT_MAX_RESULTS, List.of(), DEFAULT_MAX_MERGED_RESULTS);

    public SearchSettings {
      queryTemplate =
          queryTemplate == null || queryTemplate.isBlank() ? DEFAULT_QUERY_TEMPLATE : queryTemplate;
      if (maxResults < 1 || maxResults > 10000) {
        throw new IllegalArgumentException(
            "search maxResults must be between 1 and 10000: " + maxResults);
      }
      sources = sources == null ? List.of() : List.copyOf(sources);
      if (maxMergedResults < 1 || maxMergedResults > 10000) {
        throw new IllegalArgumentException(
            "search maxMergedResults must be between 1 and 10000: " + maxMergedResults);
      }
    }
  }

  /**
   * The event publishing settings of a tenant (FR-ES-01, feature 044, phase 1 write side; phase 2,
   * feature 062, ADR 0090): when {@code enabled}, the moves and removals that SPieGeL detects in
   * the data (FR-URI-08/10, feature 011) are published to the domain's event stream — each event
   * POSTed as a small JSON document to the {@code inboxUrl}. Publishing is best-effort and never
   * breaks the {@code 301}/{@code 410} answer that detected the event. The event types ({@code
   * "move"}, {@code "removal"}) match the {@code ?type} literals of the event stream query of
   * feature 038, so the write side and the read side of FR-ES-01 speak the same vocabulary.
   *
   * <p>Since phase 2 (feature 062) the delivery may be {@code async}: the event is then queued and
   * delivered on a background executor, so the request thread never waits for the inbox, and a
   * failed delivery (an unreachable inbox, a non-2xx answer) is retried up to {@code maxAttempts}
   * times with {@code backoffSeconds} between attempts; after the last attempt the event is
   * dropped, logged and metered. When {@code async} is false — the default — the delivery is
   * synchronous with a single best-effort attempt, exactly as feature 044 shipped it; {@code
   * maxAttempts} and {@code backoffSeconds} only apply to the asynchronous delivery.
   *
   * @param enabled whether detected moves and removals are published to the domain's event stream
   * @param inboxUrl the URL of the inbox that receives the events as JSON POSTs; required when
   *     {@code enabled}, {@code null} when publishing is disabled
   * @param async whether the events are queued and delivered on a background executor (feature 062,
   *     phase 2), so the request thread never waits for the inbox; {@code false} when the tenant
   *     configures none, which keeps feature 044's synchronous delivery
   * @param maxAttempts the maximum number of delivery attempts of one event in the asynchronous
   *     mode (feature 062), counting the first try; must be at least 1; {@link
   *     #DEFAULT_MAX_ATTEMPTS} when the tenant configures none; ignored when {@code async} is false
   * @param backoffSeconds the delay between two delivery attempts of a failed event in the
   *     asynchronous mode (feature 062), in seconds; must not be negative; {@link
   *     #DEFAULT_BACKOFF_SECONDS} when the tenant configures none; ignored when {@code async} is
   *     false
   *     <p>Insertion position (feature 062): {@code async}, {@code maxAttempts} and {@code
   *     backoffSeconds} are <strong>appended after {@code inboxUrl}</strong> within the group
   *     record, so every existing positional argument of the group keeps its meaning.
   */
  public record EventPublishing(
      boolean enabled, URI inboxUrl, boolean async, int maxAttempts, long backoffSeconds) {

    /** The default maximum number of delivery attempts (feature 062): three tries. */
    public static final int DEFAULT_MAX_ATTEMPTS = 3;

    /** The default delay between two delivery attempts (feature 062): one second. */
    public static final long DEFAULT_BACKOFF_SECONDS = 1;

    /** The event publishing settings of a tenant that configures none: nothing is published. */
    public static final EventPublishing DEFAULT =
        new EventPublishing(false, null, false, DEFAULT_MAX_ATTEMPTS, DEFAULT_BACKOFF_SECONDS);

    public EventPublishing {
      if (enabled && inboxUrl == null) {
        throw new IllegalArgumentException("eventPublishing enabled needs an inboxUrl");
      }
      if (maxAttempts < 1) {
        throw new IllegalArgumentException(
            "eventPublishing maxAttempts must be at least 1: " + maxAttempts);
      }
      if (backoffSeconds < 0) {
        throw new IllegalArgumentException(
            "eventPublishing backoffSeconds must not be negative: " + backoffSeconds);
      }
    }
  }

  /**
   * The background cache-refresh settings of a tenant (NFR-PERF-02, feature 048, phase 1, ADR 0075;
   * phase 2, feature 056, ADR 0084). When {@code enabled}, a cached description stays fresh for
   * {@code ttlSeconds} after it was stored, and the background refresher reloads it {@code
   * refreshAheadSeconds} before that expiry, so a request hits a fresh cache entry and never waits
   * for the store. When a reload fails, the stale entry may still be served for up to {@code
   * maxStaleSeconds} after the failure (stale-if-error, RFC 5861) and is dropped after; the failure
   * is logged and metered. Since phase 2 the refresh is retried within the stale window: after each
   * failure the next attempt is delayed exponentially, with jitter, up to {@code
   * maxBackoffSeconds}; a successful reload resets the backoff. When disabled — the default —
   * nothing changes: entries live until the end of the boot, exactly as before feature 048.
   *
   * @param enabled whether the background refresh runs for this tenant's cache entries
   * @param ttlSeconds how long a cached description stays fresh, in seconds; {@link
   *     #DEFAULT_TTL_SECONDS} when the tenant configures none
   * @param refreshAheadSeconds how long before the expiry the refresher reloads the entry, in
   *     seconds; must be at least 1 and smaller than {@code ttlSeconds}; {@link
   *     #DEFAULT_REFRESH_AHEAD_SECONDS} when the tenant configures none
   * @param maxStaleSeconds how long a stale entry may be served after a failed reload
   *     (stale-if-error), in seconds; {@link #DEFAULT_MAX_STALE_SECONDS} when the tenant configures
   *     none
   * @param maxBackoffSeconds the maximum delay between two refresh attempts of a failing entry, in
   *     seconds; the delay grows exponentially from one second and is capped here, with jitter
   *     (feature 056, phase 2); must be positive; {@link #DEFAULT_MAX_BACKOFF_SECONDS} when the
   *     tenant configures none
   */
  public record CacheRefresh(
      boolean enabled,
      long ttlSeconds,
      long refreshAheadSeconds,
      long maxStaleSeconds,
      long maxBackoffSeconds) {

    /** The default time-to-live of a cached description (feature 048): five minutes. */
    public static final long DEFAULT_TTL_SECONDS = 300;

    /** The default refresh-ahead window (feature 048): half a minute before the expiry. */
    public static final long DEFAULT_REFRESH_AHEAD_SECONDS = 30;

    /** The default stale-if-error bound (feature 048): one minute after a failed reload. */
    public static final long DEFAULT_MAX_STALE_SECONDS = 60;

    /** The default maximum backoff between two refresh attempts (feature 056): one minute. */
    public static final long DEFAULT_MAX_BACKOFF_SECONDS = 60;

    /** The cache-refresh settings of a tenant that configures none: the refresh is disabled. */
    public static final CacheRefresh DEFAULT =
        new CacheRefresh(
            false,
            DEFAULT_TTL_SECONDS,
            DEFAULT_REFRESH_AHEAD_SECONDS,
            DEFAULT_MAX_STALE_SECONDS,
            DEFAULT_MAX_BACKOFF_SECONDS);

    public CacheRefresh {
      if (ttlSeconds < 1) {
        throw new IllegalArgumentException(
            "cacheRefresh ttlSeconds must be positive: " + ttlSeconds);
      }
      if (refreshAheadSeconds < 1 || refreshAheadSeconds >= ttlSeconds) {
        throw new IllegalArgumentException(
            "cacheRefresh refreshAheadSeconds must be at least 1 and smaller than ttlSeconds: "
                + refreshAheadSeconds);
      }
      if (maxStaleSeconds < 0) {
        throw new IllegalArgumentException(
            "cacheRefresh maxStaleSeconds must not be negative: " + maxStaleSeconds);
      }
      if (maxBackoffSeconds < 1) {
        throw new IllegalArgumentException(
            "cacheRefresh maxBackoffSeconds must be positive: " + maxBackoffSeconds);
      }
    }
  }

  /**
   * The federated query editor settings of a tenant (FR-HTML-08, feature 052, phase 3, ADR 0025):
   * when {@code enabled}, the tenant serves an editor page at {@code /editor} — a SPARQL query
   * textarea and a results area, wired to Comunica for client-side federated querying over the
   * tenant's published sources, with the tenant's source list (its {@code sparql} endpoint URLs)
   * serialized into the page as JSON. The query runs in the visitor's browser; SPieGeL runs no
   * federated query on the server and {@code /sparql} keeps refusing {@code SERVICE} (ADR 0011).
   * All settings may be omitted; the bootstrap applies the defaults (disabled, the pinned {@link
   * #DEFAULT_COMMUNICA_VERSION}, the pinned CDN URL).
   *
   * @param enabled whether the tenant serves the editor page; when {@code false} no route is
   *     registered and the tenant answers 404 on {@code /editor}, exactly as before feature 052
   * @param comunicaVersion the pinned Comunica release whose browser build the editor loads from
   *     the Comunica project's build host, e.g. {@code "5.2.0"}; {@link #DEFAULT_COMMUNICA_VERSION}
   *     when the tenant configures none. An update is a deliberate configuration change, like any
   *     other dependency
   * @param scriptUrl the self-hosting option of feature 055 (phase 4, ADR 0083): an absolute {@code
   *     https} URL from which the editor loads the Comunica browser build instead of the pinned CDN
   *     URL, so a deployment can serve the bundle from its own host; the editor page's
   *     Content-Security-Policy allows that host instead of the CDN host. {@code null} (the
   *     default) keeps the pinned CDN URL of feature 052 exactly. Bundling the engine binary itself
   *     into the jar remains a later phase
   *     <p>Insertion position (feature 055): {@code scriptUrl} is <strong>appended after {@code
   *     comunicaVersion}</strong> as the LAST component, so every existing positional argument
   *     keeps its meaning.
   */
  public record QueryEditor(boolean enabled, String comunicaVersion, String scriptUrl) {

    /**
     * The pinned Comunica release of feature 052 (phase 3): 5.2.0, the release ADR 0025 names for
     * its federated-query robustness over SPARQL endpoints.
     */
    public static final String DEFAULT_COMMUNICA_VERSION = "5.2.0";

    /** The editor settings of a tenant that configures none: the editor is disabled. */
    public static final QueryEditor DEFAULT =
        new QueryEditor(false, DEFAULT_COMMUNICA_VERSION, null);

    public QueryEditor {
      if (comunicaVersion == null || comunicaVersion.isBlank()) {
        comunicaVersion = DEFAULT_COMMUNICA_VERSION;
      }
      if (!comunicaVersion.matches("\\d+\\.\\d+\\.\\d+([-.][0-9A-Za-z.-]+)?")) {
        throw new IllegalArgumentException(
            "queryEditor comunicaVersion must be a pinned release version such as 5.2.0: "
                + comunicaVersion);
      }
      if (scriptUrl != null && scriptUrl.isBlank()) {
        scriptUrl = null;
      }
      if (scriptUrl != null) {
        URI uri = URI.create(scriptUrl);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null) {
          throw new IllegalArgumentException(
              "queryEditor scriptUrl must be an absolute https URL such as"
                  + " https://cdn.example.org/comunica-browser.js: "
                  + scriptUrl);
        }
      }
    }

    /**
     * The URL of the Comunica browser build the editor page loads in the visitor's browser: the
     * configured {@link #scriptUrl()} when the tenant self-hosts the bundle (feature 055, phase 4),
     * otherwise the pinned CDN URL built from {@link #comunicaVersion()}. Phase 3 loaded the build
     * from the Comunica project's own host rather than serving it from SPieGeL's host (ADR 0025,
     * decision 6): the editor needs network access to that host and does not work offline; {@code
     * scriptUrl} now lets a deployment serve the pinned file from its own host, without bundling
     * the engine binary into the jar (still a later phase).
     */
    public String comunicaScriptUrl() {
      if (scriptUrl != null) {
        return scriptUrl;
      }
      return "https://rdf.js.org/comunica-browser/versions/v"
          + comunicaVersion
          + "/engines/query-sparql/comunica-browser.js";
    }
  }

  /**
   * The withdrawn-status settings of a tenant (FR-URI-09, feature 060, phase 2, ADR 0088): the
   * predicates whose presence on the described resource marks it as withdrawn or ended — a thing
   * that existed but is no longer valid, such as a dissolved organisation, a deprecated concept or
   * a withdrawn designation — and the predicate that names its successor. When the description
   * carries a status triple, the HTML document page shows a status banner at the top with the
   * status value and, when a successor triple is present, a link to the successor; the RDF answers
   * keep the status and successor triples from the store untouched, and a page without a status
   * triple renders byte-identical to before feature 060. The banner is an addition to the page, not
   * a replacement: the status and successor triples also keep their ordinary rows.
   *
   * <p>Since feature 060 the lifecycle scan of the core (FR-URI-11, ADR 0088 amending ADR 0038)
   * looks for moves and tombstones only when the resource's own description is empty apart from the
   * marker, so a {@code dct:isReplacedBy} on a resource that keeps its description names its
   * successor here instead of answering {@code 301}.
   *
   * @param statusPredicates the status predicates, as prefixed names expanded with the tenant's
   *     prefix map or as full IRIs, e.g. {@code owl:deprecated}, {@code adms:status}, {@code
   *     prov:invalidatedAtTime}; {@link #DEFAULT_STATUS_PREDICATES} when the tenant configures
   *     none. A prefixed name whose prefix is not configured matches nothing — a misconfiguration
   *     the page must not fail on, as with the image properties of FR-HTML-14; a tenant that
   *     configures no prefix map lists full IRIs. An empty list disables the banner
   * @param successorPredicate the predicate that names the successor, as a prefixed name or a full
   *     IRI, e.g. {@code dct:isReplacedBy}; {@link #DEFAULT_SUCCESSOR_PREDICATE} when the tenant
   *     configures none. The successor link is shown inside the banner, so it appears only when a
   *     status triple is present too
   */
  public record WithdrawnStatus(List<String> statusPredicates, String successorPredicate) {

    /**
     * The shipped default status predicates (FR-URI-09, feature 060): {@code owl:deprecated},
     * {@code adms:status} and {@code prov:invalidatedAtTime} — a deprecation flag, a status IRI and
     * an end date. They only match when the tenant's prefix map declares the prefix, like the
     * default image properties of FR-HTML-14.
     */
    public static final List<String> DEFAULT_STATUS_PREDICATES =
        List.of("owl:deprecated", "adms:status", "prov:invalidatedAtTime");

    /**
     * The shipped default successor predicate (FR-URI-09, feature 060): {@code dct:isReplacedBy}.
     */
    public static final String DEFAULT_SUCCESSOR_PREDICATE = "dct:isReplacedBy";

    /**
     * The withdrawn-status settings of a tenant that configures none: the shipped defaults, so a
     * description that carries a status triple shows the banner and a page without one renders
     * byte-identical to before feature 060.
     */
    public static final WithdrawnStatus DEFAULT =
        new WithdrawnStatus(DEFAULT_STATUS_PREDICATES, DEFAULT_SUCCESSOR_PREDICATE);

    /**
     * No withdrawn-status detection: no status predicate matches, so no page carries a banner. Used
     * on the HTML views that do not wire the withdrawn-status features (060 and 068), exactly as
     * the interactive map stays disabled on the overloads that do not wire feature 053. The dataset
     * description and the SPARQL result pages have wired the tenant's status since feature 068 and
     * no longer use this constant.
     */
    public static final WithdrawnStatus EMPTY = new WithdrawnStatus(List.of(), null);

    public WithdrawnStatus {
      statusPredicates =
          statusPredicates == null ? DEFAULT_STATUS_PREDICATES : List.copyOf(statusPredicates);
      successorPredicate =
          successorPredicate == null || successorPredicate.isBlank()
              ? DEFAULT_SUCCESSOR_PREDICATE
              : successorPredicate;
    }
  }

  /** The default front-page blocks (FR-HTML-09): DCAT catalogues, SKOS concept schemes, classes. */
  public static final List<Block> DEFAULT_BLOCKS =
      List.of(
          new Block(
              "Catalogues",
              "SELECT ?s ?label WHERE { ?s a <http://www.w3.org/ns/dcat#Catalog> ."
                  + " OPTIONAL { ?s <http://www.w3.org/2000/01/rdf-schema#label> ?label } }"
                  + " ORDER BY ?s",
              100),
          new Block(
              "Concept schemes",
              "SELECT ?s ?label WHERE { ?s a <http://www.w3.org/2004/02/skos/core#ConceptScheme> ."
                  + " OPTIONAL { ?s <http://www.w3.org/2000/01/rdf-schema#label> ?label } }"
                  + " ORDER BY ?s",
              100),
          new Block(
              "Classes",
              "SELECT ?s ?label WHERE { { ?s a <http://www.w3.org/2000/01/rdf-schema#Class> } UNION"
                  + " { ?s a <http://www.w3.org/2002/07/owl#Class> } OPTIONAL { ?s"
                  + " <http://www.w3.org/2000/01/rdf-schema#label> ?label } } ORDER BY ?s",
              100));

  /**
   * The default sitemap entry-point queries (FR-HTML-16): catalogues, datasets, concept schemes,
   * collections and classes; each subject is listed by its document URI, up to 1000 per query.
   */
  public static final List<Block> DEFAULT_SITEMAP_QUERIES =
      List.of(
          new Block(
              "Catalogues",
              "SELECT ?s WHERE { ?s a <http://www.w3.org/ns/dcat#Catalog> } ORDER BY ?s",
              1000),
          new Block(
              "Datasets",
              "SELECT ?s WHERE { ?s a <http://www.w3.org/ns/dcat#Dataset> } ORDER BY ?s",
              1000),
          new Block(
              "Concept schemes",
              "SELECT ?s WHERE { ?s a <http://www.w3.org/2004/02/skos/core#ConceptScheme> }"
                  + " ORDER BY ?s",
              1000),
          new Block(
              "Collections",
              "SELECT ?s WHERE { ?s a <http://www.w3.org/2004/02/skos/core#Collection> } ORDER BY ?s",
              1000),
          new Block(
              "Classes",
              "SELECT ?s WHERE { { ?s a <http://www.w3.org/2000/01/rdf-schema#Class> } UNION { ?s a"
                  + " <http://www.w3.org/2002/07/owl#Class> } } ORDER BY ?s",
              1000));

  /** The page size of a tenant that configures no {@code pageSize} (ADR 0015, decision 7). */
  public static final int DEFAULT_PAGE_SIZE = 100;

  /** The portal lists the domains from the tenant configuration (FR-HTML-08, feature 026). */
  public static final String PORTAL_SOURCE_CONFIGURATION = "configuration";

  /**
   * The portal lists the domains discovered from the umbrella tenant's own catalogue (FR-HTML-08,
   * feature 026).
   */
  public static final String PORTAL_SOURCE_CATALOGUE = "catalogue";

  /**
   * The portal lists the configured tenants and the discovered catalogue domains, merged by URI
   * (FR-HTML-08, feature 026).
   */
  public static final String PORTAL_SOURCE_BOTH = "both";

  /**
   * The default portal discovery query (FR-HTML-08, feature 026): the {@code dcat:Dataset}s of the
   * umbrella tenant's catalogue, each with its optional {@code dct:title} and {@code
   * dct:description}.
   */
  public static final String DEFAULT_PORTAL_QUERY =
      "SELECT ?s ?title ?description WHERE { ?s a <http://www.w3.org/ns/dcat#Dataset> ."
          + " OPTIONAL { ?s <http://purl.org/dc/terms/title> ?title }"
          + " OPTIONAL { ?s <http://purl.org/dc/terms/description> ?description } }"
          + " ORDER BY ?s";

  /**
   * The default image properties (FR-HTML-14, feature 024): {@code foaf:depiction}, {@code
   * schema:image} and {@code foaf:img}. The bootstrap applies them when a tenant configures no
   * {@code image-properties}; they only match when the tenant's prefix map declares the prefix.
   */
  public static final List<String> DEFAULT_IMAGE_PROPERTIES =
      List.of("foaf:depiction", "schema:image", "foaf:img");

  public TenantConfiguration {
    largeProperties = largeProperties == null ? List.of() : List.copyOf(largeProperties);
    inverseProperties = inverseProperties == null ? List.of() : List.copyOf(inverseProperties);
    examples = examples == null ? List.of() : List.copyOf(examples);
    blocks = blocks == null ? List.of() : List.copyOf(blocks);
    sitemapQueries = sitemapQueries == null ? List.of() : List.copyOf(sitemapQueries);
    if (pageSize <= 0) {
      throw new IllegalArgumentException("pageSize must be positive: " + pageSize);
    }
    portalSource = portalSource == null ? PORTAL_SOURCE_CONFIGURATION : portalSource;
    if (!portalSource.equals(PORTAL_SOURCE_CONFIGURATION)
        && !portalSource.equals(PORTAL_SOURCE_CATALOGUE)
        && !portalSource.equals(PORTAL_SOURCE_BOTH)) {
      throw new IllegalArgumentException(
          "portalSource must be "
              + PORTAL_SOURCE_CONFIGURATION
              + ", "
              + PORTAL_SOURCE_CATALOGUE
              + " or "
              + PORTAL_SOURCE_BOTH
              + ": "
              + portalSource);
    }
    portalQuery = portalQuery == null || portalQuery.isBlank() ? DEFAULT_PORTAL_QUERY : portalQuery;
    imageProperties = imageProperties == null ? List.of() : List.copyOf(imageProperties);
    imageHosts = imageHosts == null ? List.of() : List.copyOf(imageHosts);
    labelSources = labelSources == null ? LabelSources.EMPTY : labelSources;
    layouts = layouts == null ? Layouts.EMPTY : layouts;
    hierarchy = hierarchy == null ? Hierarchy.DEFAULT : hierarchy;
    renderRules = renderRules == null ? RenderRules.EMPTY : renderRules;
    mapSettings = mapSettings == null ? MapSettings.EMPTY : mapSettings;
    portalEntries = portalEntries == null ? PortalEntries.EMPTY : portalEntries;
    distributions = distributions == null ? Distributions.EMPTY : distributions;
    eventStream = eventStream == null ? EventStream.DEFAULT : eventStream;
    searchSettings = searchSettings == null ? SearchSettings.DEFAULT : searchSettings;
    eventPublishing = eventPublishing == null ? EventPublishing.DEFAULT : eventPublishing;
    cacheRefresh = cacheRefresh == null ? CacheRefresh.DEFAULT : cacheRefresh;
    queryEditor = queryEditor == null ? QueryEditor.DEFAULT : queryEditor;
    withdrawnStatus = withdrawnStatus == null ? WithdrawnStatus.DEFAULT : withdrawnStatus;
    licencePerLevel =
        licencePerLevel == null ? java.util.Map.of() : java.util.Map.copyOf(licencePerLevel);
  }

  /**
   * The licence that applies to a caller at the given access level (FR-META-02, feature 092, ADR
   * 0120): the {@code licence-per-level} override for that level when present, else the tenant
   * default {@link DatasetMetadata#licence()}, else {@code null} (no licence header, no footer
   * licence). The lookup is case-insensitive and trims the level name, because the request
   * attribute stores the lowercase level name while the configuration keys use the canonical
   * uppercase names. A pure function of the configuration: no cached or boot-computed state.
   */
  public URI licenceFor(String levelName) {
    if (levelName != null) {
      String wanted = levelName.trim();
      for (java.util.Map.Entry<String, URI> entry : licencePerLevel.entrySet()) {
        if (entry.getKey() != null && entry.getKey().trim().equalsIgnoreCase(wanted)) {
          return entry.getValue();
        }
      }
    }
    return dataset != null ? dataset.licence() : null;
  }

  /** Constructor without a JSON-LD context, large properties or page size. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints) {
    this(id, base, matchHost, matchPathPrefix, endpoints, null);
  }

  /** Constructor without large properties or a page size: no lists, the default page size. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        List.of(),
        List.of(),
        DEFAULT_PAGE_SIZE,
        java.util.Map.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  /** Constructor without a prefix map. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      int pageSize) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        List.of(),
        pageSize,
        java.util.Map.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  /** Constructor without dataset metadata. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      int pageSize,
      java.util.Map<String, String> prefixes) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        List.of(),
        pageSize,
        prefixes,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  /** Constructor with large properties and the default page size. */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        List.of(),
        DEFAULT_PAGE_SIZE,
        java.util.Map.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  /**
   * Constructor with large properties, inverse-able predicates (FR-HTML-05, feature 023), a page
   * size and a prefix map.
   */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      List<String> inverseProperties,
      int pageSize,
      java.util.Map<String, String> prefixes) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        inverseProperties,
        pageSize,
        prefixes,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        null,
        List.of(),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  /**
   * Constructor with the image settings of FR-HTML-14 (feature 024) next to the large and inverse
   * properties, the page size and the prefix map: the image properties as prefixed names (expanded
   * with {@code prefixes}), the rendition URL template with its {@code {uri}} placeholder ({@code
   * null} for the image URI itself as {@code src}) and the image hosts of the Content Security
   * Policy. The portal settings of feature 026 keep their defaults.
   */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      List<String> inverseProperties,
      int pageSize,
      java.util.Map<String, String> prefixes,
      List<String> imageProperties,
      String imageUrlTemplate,
      List<String> imageHosts) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        inverseProperties,
        pageSize,
        prefixes,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        imageProperties,
        imageUrlTemplate,
        imageHosts,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  /**
   * Constructor with the label sources of FR-HTML-11 (feature 027) next to the large and inverse
   * properties, the page size, the prefix map and the language priority: the reviewed extracts of
   * external vocabularies as classpath resources (ADR 0021), consulted for a label after the
   * description graph and before the fallback of a prefixed name or the full IRI. The portal and
   * image settings keep their defaults.
   */
  public TenantConfiguration(
      String id,
      URI base,
      String matchHost,
      String matchPathPrefix,
      List<EndpointConfiguration> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      List<String> inverseProperties,
      int pageSize,
      java.util.Map<String, String> prefixes,
      List<String> languages,
      LabelSources labelSources) {
    this(
        id,
        base,
        matchHost,
        matchPathPrefix,
        endpoints,
        jsonLdContext,
        largeProperties,
        inverseProperties,
        pageSize,
        prefixes,
        null,
        null,
        null,
        languages,
        null,
        null,
        null,
        null,
        null,
        List.of(),
        null,
        List.of(),
        labelSources,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
