package be.vlaanderen.omgeving.spiegel.config;

import be.vlaanderen.omgeving.spiegel.config.EndpointProperties.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Validates the YAML configuration at start-up (ADR 0028, decision 3). One violation stops
 * start-up; all violations are named (AC-5.4).
 *
 * <p>Checks what Bean Validation cannot: references between data sources, tenants and endpoints,
 * templates whose variable patterns compile, overlapping endpoints with equal precedence (AC-5.6),
 * the rules on profiles (AC-5.11) and the rules on large properties: a page size within bounds and
 * prefixed names (ADR 0015). Query templates are trusted configuration and are not checked (ADR
 * 0011, amended 2026-12-17).
 */
@Component
public class ConfigurationValidator {

  /** The default endpoints of a tenant that configures none (ADR 0031, decision 13). */
  public static final EndpointProperties DEFAULT_REDIRECT =
      new EndpointProperties(
          Kind.REDIRECT,
          "/id/{concept}/{id}",
          "/doc/{concept}/{id}",
          303,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null);

  public static final EndpointProperties DEFAULT_DOCUMENT =
      new EndpointProperties(
          Kind.DOCUMENT,
          "/doc/{concept}/{id}",
          null,
          null,
          "{base}/id/{concept}/{id}",
          null,
          null,
          null,
          null,
          null,
          null,
          null,
          null);

  /** The default SPARQL endpoint of a tenant that configures none (ADR 0031, decision 13). */
  public static final EndpointProperties DEFAULT_SPARQL =
      new EndpointProperties(
          Kind.SPARQL, "/sparql", null, null, null, null, null, null, null, null, null, null, null);

  /** The default front page of a tenant that configures none (ADR 0031, decision 13). */
  public static final EndpointProperties DEFAULT_PAGE =
      new EndpointProperties(
          Kind.PAGE, "/", null, null, null, null, null, null, null, null, null, null, null);

  public ConfigurationValidator(SpiegelProperties properties) {
    List<String> violations = validate(properties);
    if (!violations.isEmpty()) {
      throw new InvalidConfigurationException(violations);
    }
  }

  /**
   * Validates the configuration.
   *
   * @param properties the bound properties
   * @return every violation found, empty when the configuration is valid
   */
  public static List<String> validate(SpiegelProperties properties) {
    List<String> violations = new ArrayList<>();
    Map<String, DataSourceProperties> dataSources =
        properties.dataSources() == null ? Map.of() : properties.dataSources();
    Map<String, TenantProperties> tenants =
        properties.tenants() == null ? Map.of() : properties.tenants();

    if (tenants.isEmpty()) {
      violations.add("at least one tenant is required under spiegel.tenants");
    }
    if (tenants.size() > 1) {
      tenants.forEach(
          (name, tenant) -> {
            if (tenant.match() == null) {
              violations.add(
                  "tenant '"
                      + name
                      + "' has no match: required when several tenants are configured (AC-5.9)");
            }
          });
    }
    dataSources.forEach(
        (name, dataSource) -> {
          if (!"sparql".equals(dataSource.kind())
              && !"csv".equals(dataSource.kind())
              && !"json".equals(dataSource.kind())
              && !"postgresql".equals(dataSource.kind())
              && !"trino".equals(dataSource.kind())
              && !"xml".equals(dataSource.kind())) {
            violations.add(
                "data source '"
                    + name
                    + "' has unsupported kind '"
                    + dataSource.kind()
                    + "': only 'sparql', 'csv', 'json', 'postgresql', 'trino' and 'xml' are supported");
          }
          if (Boolean.TRUE.equals(dataSource.emissionOrder())
              && !"sparql".equals(dataSource.kind())) {
            violations.add(
                "data source '"
                    + name
                    + "': emission-order is only allowed for kind 'sparql' (opt-in per verified"
                    + " data source)");
          }
          if ("csv".equals(dataSource.kind())) {
            validateCsvMapping(name, dataSource, violations);
          }
          if ("json".equals(dataSource.kind())) {
            validateJsonMapping(name, dataSource, violations);
          }
          if ("postgresql".equals(dataSource.kind())) {
            validatePostgresqlMapping(name, dataSource, violations);
          }
          if ("trino".equals(dataSource.kind())) {
            validateTrinoMapping(name, dataSource, violations);
          }
          if ("xml".equals(dataSource.kind())) {
            validateXmlMapping(name, dataSource, violations);
          }
          if (dataSource.levelCredentialKeys() != null) {
            for (String level : dataSource.levelCredentialKeys().keySet()) {
              try {
                be.vlaanderen.omgeving.spiegel.model.AccessLevel.valueOf(
                    level.trim().toUpperCase(java.util.Locale.ROOT));
              } catch (IllegalArgumentException | NullPointerException e) {
                violations.add(
                    "data source '"
                        + name
                        + "': level-credential-key '"
                        + level
                        + "' is not an access level (FR-AC-03)");
              }
            }
          }
          if (Boolean.FALSE.equals(dataSource.graphPermissions())
              && dataSource.levelCredentialKeys() != null
              && dataSource.levelCredentialKeys().size() >= 2) {
            // ADR 0011, decisions 6-7, as implemented in the tech-ontop follow-up (Option A of
            // the design analysis): a source that declares it does NOT enforce graph permissions
            // and is explicitly configured for several access levels on one URL is refused. The
            // undeclared case keeps today's behaviour. The credential-fallback case (unmapped
            // levels of a multi-level tenant reaching one source) is Option B, implemented below
            // in validateGraphPermissionsReachability now that per-level routing exists.
            violations.add(
                "data source '"
                    + name
                    + "': graph-permissions is false but level-credential-keys names "
                    + dataSource.levelCredentialKeys().size()
                    + " access levels; a source without graph permissions serves one access"
                    + " level only (ADR 0011, decisions 6-7)");
          }
          if (dataSource.url() == null) {
            violations.add("data source '" + name + "' has no url");
          }
        });
    tenants.forEach(
        (tenantName, tenant) -> validateTenant(tenantName, tenant, dataSources, violations));
    validateGraphPermissionsReachability(dataSources, tenants, violations);
    return violations;
  }

  /**
   * The configured-query-path single-level rule with the 2026-12-25 approvals (ADR 0011, decisions
   * 6-7, tech-ontop follow-up, work item A, option B): a data source that declares {@code
   * graph-permissions: false} may be reached by at most one access level. The reaching levels are
   * counted over the query paths the configuration determines: every document or collection
   * endpoint resolves a source per level (its {@code data-sources-per-level} entry, else its {@code
   * data-source}, else the tenant's default), and every {@code sparql} endpoint is queried by every
   * level of the tenant on one URL with credential fallback ({@code
   * SparqlQueryPort.authorizationFor}), so all of the tenant's levels reach that endpoint's source.
   * A {@code search} endpoint counts {@code PUBLIC} only — approval 2 (2026-12-25), matching the
   * anonymous runtime ({@code SearchEndpointHandler.runSearch} runs one keyword as {@code
   * UserContext.of("anonymous", Set.of())}) — for its primary source and, since FR-SRCH-02 (feature
   * 054, ADR 0082), for every cross-source fan-out source the runtime wires from {@code
   * search-settings.sources} ({@code ApplicationConfig.crossSourceSearchServices}: each named
   * source that is a configured SPARQL data source is queried on its own URL with its own
   * credentials; a named source that is not is skipped at boot and counts for nothing here).
   * Approval 1 (2026-12-25) counts the six further PUBLIC query paths when actually active, all
   * anonymously at the public level: the front-page blocks and the events query on their endpoint's
   * own data source first, else the tenant default ({@code EndpointRouteRegistrar.registerPage} /
   * {@code registerEvents}; shared default blocks and event query always exist, and a source that
   * resolves to nothing runs no query); the sitemap and the void/dataset-description statistics on
   * the tenant default for every tenant ({@code EndpointRouteRegistrar.registerSitemap} / {@code
   * statisticsOf}, registered outside the endpoint loop); the thesaurus hierarchy only when enabled
   * and a document endpoint exists, on the tenant default through the document registration; and
   * the portal catalogue with a portal endpoint in every portal-source mode (catalogue, both and
   * configuration including unset — turn-10 decision, measured runtime), on the tenant default.
   * Example queries run through the already-counted {@code /sparql} endpoint and add no duplicate
   * path. Since validation security review turn 1 (item 3) the approval-1 routes count only when
   * the resolved source is a configured SPARQL data source — ApplicationConfig.dataSourceBindings
   * creates a query binding only for kind {@code sparql}, so any other kind runs no query there.
   * The per-route contributions are exposed through the package-private {@code routeLevels} seam so
   * each route is tested and mutation-tested independently (security review turn 1, item 2). The
   * conservative option-A rule (explicit {@code level-credential-keys} for several levels) stays in
   * force next to this one; undeclared {@code graph-permissions} never fires here.
   */
  private static void validateGraphPermissionsReachability(
      Map<String, DataSourceProperties> dataSources,
      Map<String, TenantProperties> tenants,
      List<String> violations) {
    dataSources.forEach(
        (name, dataSource) -> {
          if (!Boolean.FALSE.equals(dataSource.graphPermissions())) {
            return;
          }
          Set<String> levels = new java.util.HashSet<>();
          routeLevels(name, dataSources, tenants).values().forEach(levels::addAll);
          if (levels.size() >= 2) {
            violations.add(
                "data source '"
                    + name
                    + "': graph-permissions is false but "
                    + levels.size()
                    + " access levels reach it through the configured query paths: "
                    + levels.stream().sorted().toList()
                    + "; a source without graph permissions serves one access level only (ADR"
                    + " 0011, decisions 6-7; ADR 0116, work item A option B)");
          }
        });
  }

  /**
   * The counted query routes of the single-level rule (validation security review turn 1,
   * 2026-12-25): each route's contribution is recorded separately, so every route can be evidenced
   * and mutation-tested independently instead of collapsing into one level set.
   */
  enum QueryRoute {
    DOCUMENT_OR_COLLECTION,
    SPARQL,
    SEARCH_PRIMARY,
    SEARCH_FANOUT,
    PAGE_BLOCKS,
    EVENTS,
    SITEMAP,
    STATISTICS,
    PORTAL_CATALOGUE,
    HIERARCHY
  }

  /**
   * The access levels that reach one data source through each counted query route, unioned over
   * tenants. Package-private seam for the per-route tests (validation security review turn 1): a
   * route contributes only when it actually runs a query at runtime. The routes added by approval 1
   * (2026-12-25) — page blocks, events, sitemap, statistics, portal catalogue, hierarchy — count
   * only when the resolved source is a configured SPARQL data source, because
   * ApplicationConfig.dataSourceBindings creates a query binding only for kind {@code sparql}; on
   * any other kind the runtime runs no query there (security review turn 1, item 3).
   */
  static Map<QueryRoute, Set<String>> routeLevels(
      String name,
      Map<String, DataSourceProperties> dataSources,
      Map<String, TenantProperties> tenants) {
    Map<QueryRoute, Set<String>> byRoute = new java.util.EnumMap<>(QueryRoute.class);
    tenants.forEach(
        (tenantName, tenant) -> {
          Set<String> tenantLevels = levelsOf(tenant);
          endpointsOf(tenant)
              .forEach(
                  (endpointName, endpoint) -> {
                    if (endpoint.kind() == Kind.DOCUMENT || endpoint.kind() == Kind.COLLECTION) {
                      for (String level : tenantLevels) {
                        if (name.equals(resolveSource(endpoint, level, tenant))) {
                          addRouteLevel(byRoute, QueryRoute.DOCUMENT_OR_COLLECTION, level);
                        }
                      }
                    } else if (endpoint.kind() == Kind.SPARQL) {
                      String source =
                          endpoint.dataSource() != null
                              ? endpoint.dataSource()
                              : tenant.defaultDataSource();
                      if (name.equals(source)) {
                        tenantLevels.forEach(
                            level -> addRouteLevel(byRoute, QueryRoute.SPARQL, level));
                      }
                    } else if (endpoint.kind() == Kind.SEARCH) {
                      // Approval 2 (2026-12-25): the runtime runs one keyword anonymously at the
                      // public level (SearchEndpointHandler.runSearch), so the primary source
                      // counts PUBLIC only, not every tenant level. Recorded residual: the runtime
                      // wires the primary port only for a configured SPARQL source
                      // (ApplicationConfig.searchPorts), but the primary count is deliberately not
                      // kind-filtered — conservative safe direction, decision pending (ADR 0116).
                      String source =
                          endpoint.dataSource() != null
                              ? endpoint.dataSource()
                              : tenant.defaultDataSource();
                      if (name.equals(source)) {
                        addRouteLevel(byRoute, QueryRoute.SEARCH_PRIMARY, "PUBLIC");
                      }
                      // FR-SRCH-02 (feature 054, ADR 0082) with approval 2: the runtime fans a
                      // search out to every configured SPARQL source of search-settings.sources
                      // (ApplicationConfig.crossSourceSearchServices, which skips a named source
                      // that is not a configured SPARQL data source); each wired fan-out source
                      // also counts PUBLIC only.
                      for (String fanOut : searchSourcesOf(tenant)) {
                        DataSourceProperties wired = dataSources.get(fanOut);
                        if (wired != null && "sparql".equals(wired.kind()) && name.equals(fanOut)) {
                          addRouteLevel(byRoute, QueryRoute.SEARCH_FANOUT, "PUBLIC");
                        }
                      }
                    } else if (endpoint.kind() == Kind.PAGE || endpoint.kind() == Kind.EVENTS) {
                      // Approval 1 (2026-12-25) with the security-review turn 1 kind gate: the
                      // front-page blocks and the events query run anonymously at the public level
                      // on the endpoint's own data source first, else the tenant default
                      // (EndpointRouteRegistrar.registerPage / registerEvents); blocks and the
                      // event query always exist (shared defaults), a source that resolves to
                      // nothing runs no query, and a resolved source that is not a configured
                      // SPARQL data source has no query binding and runs no query either.
                      String source =
                          endpoint.dataSource() != null
                              ? endpoint.dataSource()
                              : tenant.defaultDataSource();
                      if (name.equals(source) && isSparqlSource(dataSources, source)) {
                        addRouteLevel(
                            byRoute,
                            endpoint.kind() == Kind.PAGE
                                ? QueryRoute.PAGE_BLOCKS
                                : QueryRoute.EVENTS,
                            "PUBLIC");
                      }
                    } else if (endpoint.kind() == Kind.PORTAL) {
                      // Approval 1 (2026-12-25) with the turn-10 decision (option a, inside the
                      // approved "all six active PUBLIC routes" scope): the portal catalogue query
                      // runs anonymously on the tenant default in EVERY portal-source mode when
                      // the default resolves to a configured SPARQL data source — catalogue and
                      // both through domainsOf (feature 026), configuration (including unset,
                      // which the runtime defaults to configuration) through the HTML serve path
                      // (measured: security review turn 1 item 5, PortalIntegrationTest). A default
                      // that resolves to nothing or to a non-SPARQL source has no query binding
                      // and runs no query. Fail-closed validator-only change; no handler logic.
                      String portalSource = tenant.portalSource();
                      String source = tenant.defaultDataSource();
                      boolean catalogueMode =
                          "catalogue".equals(portalSource) || "both".equals(portalSource);
                      boolean configurationMode =
                          portalSource == null || "configuration".equals(portalSource);
                      if ((catalogueMode || configurationMode)
                          && name.equals(source)
                          && isSparqlSource(dataSources, source)) {
                        addRouteLevel(byRoute, QueryRoute.PORTAL_CATALOGUE, "PUBLIC");
                      }
                    }
                  });
          // Approval 1 with the security-review turn 1 kind gate: the sitemap and the
          // void/dataset-description statistics are distinct routes registered per tenant outside
          // the endpoint loop (EndpointRouteRegistrar.registerSitemap / statisticsOf), each
          // running anonymously on the tenant default for every tenant whose default is a
          // configured SPARQL data source; a default that resolves to nothing or to a non-SPARQL
          // source runs no query. Recorded as separate routes so each is evidenced and
          // mutation-tested independently.
          String defaultSource = tenant.defaultDataSource();
          if (name.equals(defaultSource) && isSparqlSource(dataSources, defaultSource)) {
            addRouteLevel(byRoute, QueryRoute.SITEMAP, "PUBLIC");
          }
          if (name.equals(defaultSource) && isSparqlSource(dataSources, defaultSource)) {
            addRouteLevel(byRoute, QueryRoute.STATISTICS, "PUBLIC");
          }
          // The thesaurus hierarchy runs only when enabled and a document endpoint exists,
          // anonymously on the same tenant default through the document registration
          // (EndpointRouteRegistrar.registerDocument -> ThesaurusHierarchy), with the same kind
          // gate.
          if (hierarchyEnabled(tenant)
              && hasEndpoint(tenant, Kind.DOCUMENT)
              && name.equals(defaultSource)
              && isSparqlSource(dataSources, defaultSource)) {
            addRouteLevel(byRoute, QueryRoute.HIERARCHY, "PUBLIC");
          }
        });
    return byRoute;
  }

  /** Adds one level to one route's contribution (security review turn 1 seam). */
  private static void addRouteLevel(
      Map<QueryRoute, Set<String>> byRoute, QueryRoute route, String level) {
    byRoute.computeIfAbsent(route, key -> new java.util.HashSet<>()).add(level);
  }

  /**
   * Whether the named source is a configured SPARQL data source — the only kind for which
   * ApplicationConfig.dataSourceBindings creates a query binding, so the only kind on which the
   * approval-1 query routes actually run (security review turn 1, item 3).
   */
  private static boolean isSparqlSource(
      Map<String, DataSourceProperties> dataSources, String source) {
    DataSourceProperties dataSource = source == null ? null : dataSources.get(source);
    return dataSource != null && "sparql".equals(dataSource.kind());
  }

  /**
   * The access levels of a tenant: the distinct values of its role-to-level mapping, normalized to
   * upper case, plus PUBLIC, which anonymous callers always have (FR-AC-02).
   */
  private static Set<String> levelsOf(TenantProperties tenant) {
    Set<String> levels = new java.util.HashSet<>();
    levels.add("PUBLIC");
    if (tenant.accessLevels() != null) {
      tenant.accessLevels().values().stream()
          .filter(java.util.Objects::nonNull)
          .map(level -> level.trim().toUpperCase(java.util.Locale.ROOT))
          .forEach(levels::add);
    }
    return levels;
  }

  /**
   * The effective endpoints of a tenant: the configured ones, or the default set of ADR 0031,
   * decision 13 when none are configured — the same fallback {@code ApplicationConfig.endpointsOf}
   * applies at runtime.
   */
  private static Map<String, EndpointProperties> endpointsOf(TenantProperties tenant) {
    return tenant.endpoints() == null || tenant.endpoints().isEmpty()
        ? Map.of(
            "id", DEFAULT_REDIRECT,
            "doc", DEFAULT_DOCUMENT,
            "sparql", DEFAULT_SPARQL,
            "page", DEFAULT_PAGE)
        : tenant.endpoints();
  }

  /**
   * The data source a document or collection endpoint resolves for one access level (ADR 0116, work
   * item B): the {@code data-sources-per-level} entry for the level (keys compared normalized),
   * else the endpoint's {@code data-source}, else the tenant's default.
   */
  private static String resolveSource(
      EndpointProperties endpoint, String level, TenantProperties tenant) {
    String mapped = null;
    for (Map.Entry<String, String> entry : endpoint.dataSourcesPerLevel().entrySet()) {
      if (entry.getKey() != null
          && entry.getKey().trim().toUpperCase(java.util.Locale.ROOT).equals(level)) {
        mapped = entry.getValue();
        break;
      }
    }
    if (mapped != null) {
      return mapped;
    }
    return endpoint.dataSource() != null ? endpoint.dataSource() : tenant.defaultDataSource();
  }

  /**
   * The cross-source fan-out sources of a tenant (FR-SRCH-02, feature 054): the configured {@code
   * search-settings.sources}, empty when none are named — the same list {@code
   * ApplicationConfig.searchSettingsOf} passes to the cross-source search service.
   */
  private static List<String> searchSourcesOf(TenantProperties tenant) {
    return tenant.searchSettings() == null || tenant.searchSettings().sources() == null
        ? List.of()
        : tenant.searchSettings().sources();
  }

  /**
   * Whether the tenant's thesaurus hierarchy is enabled (approval 1, 2026-12-25): only an explicit
   * {@code hierarchy.enabled: true} activates the route; the shared default is disabled (the same
   * reading {@code ApplicationConfig.hierarchyOf} applies at runtime).
   */
  private static boolean hierarchyEnabled(TenantProperties tenant) {
    return tenant.hierarchy() != null && Boolean.TRUE.equals(tenant.hierarchy().enabled());
  }

  /**
   * Whether the tenant has an endpoint of the given kind, over the same effective endpoint set
   * {@link #endpointsOf} uses (approval 1, 2026-12-25).
   */
  private static boolean hasEndpoint(TenantProperties tenant, Kind kind) {
    return endpointsOf(tenant).values().stream().anyMatch(endpoint -> endpoint.kind() == kind);
  }

  /**
   * Validates the column-to-predicate mapping of a {@code csv} data source (feature 043, FR-DS-02):
   * a subject template and at least one column mapping, each with a column and a predicate, and a
   * literal that is either typed or language-tagged, never both.
   */
  private static void validateCsvMapping(
      String name, DataSourceProperties dataSource, List<String> violations) {
    String prefix = "data source '" + name + "': ";
    DataSourceProperties.CsvMapping mapping = dataSource.mapping();
    if (mapping == null) {
      violations.add(prefix + "kind csv requires a mapping (FR-DS-02)");
      return;
    }
    if (mapping.subjectTemplate() == null || mapping.subjectTemplate().isBlank()) {
      violations.add(prefix + "the csv mapping has no subject-template (FR-DS-02)");
    }
    if (mapping.columns().isEmpty()) {
      violations.add(prefix + "the csv mapping has no column mappings (FR-DS-02)");
    }
    for (DataSourceProperties.ColumnMapping column : mapping.columns()) {
      if (column.column() == null || column.column().isBlank()) {
        violations.add(prefix + "a csv column mapping has no column (FR-DS-02)");
      }
      if (column.predicate() == null || column.predicate().isBlank()) {
        violations.add(prefix + "csv column '" + column.column() + "' has no predicate (FR-DS-02)");
      }
      if (column.datatype() != null
          && !column.datatype().isBlank()
          && column.language() != null
          && !column.language().isBlank()) {
        violations.add(
            prefix
                + "csv column '"
                + column.column()
                + "' has both datatype and language (FR-DS-02)");
      }
    }
  }

  /**
   * Validates the pointer-to-predicate mapping of a {@code json} data source (feature 045,
   * FR-DS-02): a rows pointer, a subject template and at least one pointer mapping, each with a
   * pointer and a predicate, and a literal that is either typed or language-tagged, never both.
   */
  private static void validateJsonMapping(
      String name, DataSourceProperties dataSource, List<String> violations) {
    String prefix = "data source '" + name + "': ";
    DataSourceProperties.JsonMapping mapping = dataSource.jsonMapping();
    if (mapping == null) {
      violations.add(prefix + "kind json requires a json-mapping (FR-DS-02)");
      return;
    }
    if (mapping.rowsPointer() == null || mapping.rowsPointer().isBlank()) {
      violations.add(prefix + "the json-mapping has no rows-pointer (FR-DS-02)");
    }
    if (mapping.subjectTemplate() == null || mapping.subjectTemplate().isBlank()) {
      violations.add(prefix + "the json-mapping has no subject-template (FR-DS-02)");
    }
    if (mapping.mappings().isEmpty()) {
      violations.add(prefix + "the json-mapping has no pointer mappings (FR-DS-02)");
    }
    for (DataSourceProperties.PointerMapping pointer : mapping.mappings()) {
      if (pointer.pointer() == null || pointer.pointer().isBlank()) {
        violations.add(prefix + "a json pointer mapping has no pointer (FR-DS-02)");
      }
      if (pointer.predicate() == null || pointer.predicate().isBlank()) {
        violations.add(
            prefix + "json pointer '" + pointer.pointer() + "' has no predicate (FR-DS-02)");
      }
      if (pointer.datatype() != null
          && !pointer.datatype().isBlank()
          && pointer.language() != null
          && !pointer.language().isBlank()) {
        violations.add(
            prefix
                + "json pointer '"
                + pointer.pointer()
                + "' has both datatype and language (FR-DS-02)");
      }
    }
  }

  /**
   * Validates the table mapping of a {@code postgresql} data source (feature 046, FR-DS-02, phase
   * 1): a table, a subject template and at least one column mapping, each with a column and a
   * predicate, and a literal that is either typed or language-tagged, never both.
   */
  private static void validatePostgresqlMapping(
      String name, DataSourceProperties dataSource, List<String> violations) {
    String prefix = "data source '" + name + "': ";
    DataSourceProperties.PostgresqlMapping mapping = dataSource.postgresqlMapping();
    if (mapping == null) {
      violations.add(prefix + "kind postgresql requires a postgresql-mapping (FR-DS-02)");
      return;
    }
    if (mapping.table() == null || mapping.table().isBlank()) {
      violations.add(prefix + "the postgresql mapping has no table (FR-DS-02)");
    }
    if (mapping.subjectTemplate() == null || mapping.subjectTemplate().isBlank()) {
      violations.add(prefix + "the postgresql mapping has no subject-template (FR-DS-02)");
    }
    if (mapping.columns().isEmpty()) {
      violations.add(prefix + "the postgresql mapping has no column mappings (FR-DS-02)");
    }
    for (DataSourceProperties.ColumnMapping column : mapping.columns()) {
      if (column.column() == null || column.column().isBlank()) {
        violations.add(prefix + "a postgresql column mapping has no column (FR-DS-02)");
      }
      if (column.predicate() == null || column.predicate().isBlank()) {
        violations.add(
            prefix + "postgresql column '" + column.column() + "' has no predicate (FR-DS-02)");
      }
      if (column.datatype() != null
          && !column.datatype().isBlank()
          && column.language() != null
          && !column.language().isBlank()) {
        violations.add(
            prefix
                + "postgresql column '"
                + column.column()
                + "' has both datatype and language (FR-DS-02)");
      }
    }
  }

  /**
   * Validates the table mapping of a {@code trino} data source (feature 049, FR-DS-02, phase 1): a
   * table, a subject template and at least one column mapping, each with a column and a predicate,
   * and a literal that is either typed or language-tagged, never both.
   */
  private static void validateTrinoMapping(
      String name, DataSourceProperties dataSource, List<String> violations) {
    String prefix = "data source '" + name + "': ";
    DataSourceProperties.TrinoMapping mapping = dataSource.trinoMapping();
    if (mapping == null) {
      violations.add(prefix + "kind trino requires a trino-mapping (FR-DS-02)");
      return;
    }
    if (mapping.table() == null || mapping.table().isBlank()) {
      violations.add(prefix + "the trino mapping has no table (FR-DS-02)");
    }
    if (mapping.subjectTemplate() == null || mapping.subjectTemplate().isBlank()) {
      violations.add(prefix + "the trino mapping has no subject-template (FR-DS-02)");
    }
    if (mapping.columns().isEmpty()) {
      violations.add(prefix + "the trino mapping has no column mappings (FR-DS-02)");
    }
    for (DataSourceProperties.ColumnMapping column : mapping.columns()) {
      if (column.column() == null || column.column().isBlank()) {
        violations.add(prefix + "a trino column mapping has no column (FR-DS-02)");
      }
      if (column.predicate() == null || column.predicate().isBlank()) {
        violations.add(
            prefix + "trino column '" + column.column() + "' has no predicate (FR-DS-02)");
      }
      if (column.datatype() != null
          && !column.datatype().isBlank()
          && column.language() != null
          && !column.language().isBlank()) {
        violations.add(
            prefix
                + "trino column '"
                + column.column()
                + "' has both datatype and language (FR-DS-02)");
      }
    }
    for (DataSourceProperties.IdColumnCastProperties cast : mapping.idColumnCasts()) {
      if (cast.column() == null || cast.column().isBlank()) {
        violations.add(prefix + "a trino id-column cast has no column (FR-DS-02)");
      }
      if (cast.type() == null || cast.type().isBlank()) {
        violations.add(
            prefix + "trino id-column cast '" + cast.column() + "' has no type (FR-DS-02)");
      }
    }
  }

  /**
   * Validates the XPath-to-predicate mapping of an {@code xml} data source (feature 057, FR-DS-02,
   * phase 1; feature 080, phase 2): a rows XPath, a subject template and at least one XPath
   * mapping, each with an XPath and a predicate, and a literal that is either typed or
   * language-tagged, never both; the in-memory record threshold, when configured, must not be
   * negative.
   */
  private static void validateXmlMapping(
      String name, DataSourceProperties dataSource, List<String> violations) {
    String prefix = "data source '" + name + "': ";
    DataSourceProperties.XmlMapping mapping = dataSource.xmlMapping();
    if (mapping == null) {
      violations.add(prefix + "kind xml requires an xml-mapping (FR-DS-02)");
      return;
    }
    if (mapping.rowsXpath() == null || mapping.rowsXpath().isBlank()) {
      violations.add(prefix + "the xml-mapping has no rows-xpath (FR-DS-02)");
    }
    if (mapping.subjectTemplate() == null || mapping.subjectTemplate().isBlank()) {
      violations.add(prefix + "the xml-mapping has no subject-template (FR-DS-02)");
    }
    if (mapping.mappings().isEmpty()) {
      violations.add(prefix + "the xml-mapping has no XPath mappings (FR-DS-02)");
    }
    if (mapping.maxInMemoryRows() != null && mapping.maxInMemoryRows() < 0) {
      violations.add(prefix + "the xml-mapping has a negative max-in-memory-rows (FR-DS-02)");
    }
    for (DataSourceProperties.XPathMapping xpath : mapping.mappings()) {
      if (xpath.xpath() == null || xpath.xpath().isBlank()) {
        violations.add(prefix + "an xml XPath mapping has no xpath (FR-DS-02)");
      }
      if (xpath.predicate() == null || xpath.predicate().isBlank()) {
        violations.add(prefix + "xml XPath '" + xpath.xpath() + "' has no predicate (FR-DS-02)");
      }
      if (xpath.datatype() != null
          && !xpath.datatype().isBlank()
          && xpath.language() != null
          && !xpath.language().isBlank()) {
        violations.add(
            prefix + "xml XPath '" + xpath.xpath() + "' has both datatype and language (FR-DS-02)");
      }
    }
  }

  private static String prefix0(String prefix, String tenantName) {
    return "tenant '" + tenantName + "': ";
  }

  private static void validateTenant(
      String tenantName,
      TenantProperties tenant,
      Map<String, DataSourceProperties> dataSources,
      List<String> violations) {
    String prefix = "tenant '" + tenantName + "': ";
    if (tenant.base() == null) {
      violations.add(prefix + "base is required");
    }
    if (tenant.defaultDataSource() != null
        && !dataSources.containsKey(tenant.defaultDataSource())) {
      violations.add(
          prefix
              + "default-data-source '"
              + tenant.defaultDataSource()
              + "' is not a configured data source (AC-5.7)");
    }
    if (tenant.jsonLdContext() != null && !tenant.jsonLdContext().startsWith("/")) {
      violations.add(
          prefix + "json-ld-context must start with '/' when present: " + tenant.jsonLdContext());
    }
    if (tenant.pageSize() != null
        && (tenant.pageSize() < 1 || tenant.pageSize() > TenantProperties.MAX_PAGE_SIZE)) {
      violations.add(
          prefix
              + "page-size must be between 1 and "
              + TenantProperties.MAX_PAGE_SIZE
              + " when present: "
              + tenant.pageSize());
    }
    if (tenant.accessLevels() != null) {
      tenant
          .accessLevels()
          .forEach(
              (role, level) -> {
                try {
                  be.vlaanderen.omgeving.spiegel.model.AccessLevel.valueOf(
                      level.trim().toUpperCase(java.util.Locale.ROOT));
                } catch (IllegalArgumentException | NullPointerException e) {
                  violations.add(
                      prefix
                          + "access-levels maps role '"
                          + role
                          + "' to unknown level '"
                          + level
                          + "' (FR-AC-02)");
                }
              });
    }
    if (tenant.licencePerLevel() != null) {
      tenant
          .licencePerLevel()
          .forEach(
              (level, licence) -> {
                try {
                  be.vlaanderen.omgeving.spiegel.model.AccessLevel.valueOf(
                      level.trim().toUpperCase(java.util.Locale.ROOT));
                } catch (IllegalArgumentException | NullPointerException e) {
                  violations.add(
                      prefix
                          + "licence-per-level names unknown level '"
                          + level
                          + "' (FR-META-02)");
                }
              });
    }
    for (TenantProperties.ExampleProperties example : tenant.examples()) {
      if (example.name() == null || example.name().isBlank()) {
        violations.add(prefix + "an example query has no name (FR-SPARQL-04)");
      }
      if (example.file() == null || example.file().isBlank()) {
        violations.add(
            prefix + "example query '" + example.name() + "' has no .rq file (FR-SPARQL-04)");
      }
    }
    for (TenantProperties.BlockProperties sitemapQuery : tenant.sitemapQueries()) {
      if (sitemapQuery.name() == null || sitemapQuery.name().isBlank()) {
        violations.add(prefix + "a sitemap query has no name (FR-HTML-16)");
      }
      if (sitemapQuery.query() == null || sitemapQuery.query().isBlank()) {
        violations.add(
            prefix + "sitemap query '" + sitemapQuery.name() + "' has no query (FR-HTML-16)");
      }
    }
    for (TenantProperties.BlockProperties block : tenant.blocks()) {
      if (block.name() == null || block.name().isBlank()) {
        violations.add(prefix + "a front-page block has no name (FR-HTML-09)");
      }
      if (block.query() == null || block.query().isBlank()) {
        violations.add(
            prefix + "front-page block '" + block.name() + "' has no query (FR-HTML-09)");
      }
      if (block.limit() != null && (block.limit() < 1 || block.limit() > 1000)) {
        violations.add(
            prefix
                + "front-page block '"
                + block.name()
                + "' has limit "
                + block.limit()
                + ", which is not between 1 and 1000 (FR-HTML-09)");
      }
    }
    for (String largeProperty : tenant.largeProperties()) {
      if (largeProperty == null || !largeProperty.contains(":")) {
        violations.add(
            prefix
                + "large-properties entry '"
                + largeProperty
                + "' is not a prefixed name: it must contain ':'");
      }
    }
    for (String inverseProperty : tenant.inverseProperties()) {
      if (inverseProperty == null || !inverseProperty.contains(":")) {
        violations.add(
            prefix
                + "inverse-properties entry '"
                + inverseProperty
                + "' is not a prefixed name: it must contain ':' (FR-HTML-05)");
      }
    }
    if (tenant.portalSource() != null
        && !tenant.portalSource().equals("configuration")
        && !tenant.portalSource().equals("catalogue")
        && !tenant.portalSource().equals("both")) {
      violations.add(
          prefix
              + "portal-source must be configuration, catalogue or both (FR-HTML-08): "
              + tenant.portalSource());
    }
    for (String imageProperty : tenant.imageProperties()) {
      if (imageProperty == null || !imageProperty.contains(":")) {
        violations.add(
            prefix
                + "image-properties entry '"
                + imageProperty
                + "' is not a prefixed name: it must contain ':' (FR-HTML-14)");
      }
    }

    Map<String, EndpointProperties> endpoints =
        tenant.endpoints() == null || tenant.endpoints().isEmpty()
            ? Map.of(
                "id", DEFAULT_REDIRECT,
                "doc", DEFAULT_DOCUMENT,
                "sparql", DEFAULT_SPARQL,
                "page", DEFAULT_PAGE)
            : tenant.endpoints();

    List<Map.Entry<String, EndpointProperties>> parsed = new ArrayList<>();
    endpoints.forEach(
        (endpointName, endpoint) -> {
          String ep = prefix + "endpoint '" + endpointName + "': ";
          if (endpoint.kind() == null) {
            violations.add(ep + "kind is required");
            return;
          }
          if (endpoint.kind() != Kind.REDIRECT
              && endpoint.kind() != Kind.DOCUMENT
              && endpoint.kind() != Kind.STATIC
              && endpoint.kind() != Kind.SPARQL
              && endpoint.kind() != Kind.PAGE
              && endpoint.kind() != Kind.PORTAL
              && endpoint.kind() != Kind.COLLECTION
              && endpoint.kind() != Kind.EVENTS
              && endpoint.kind() != Kind.SEARCH) {
            violations.add(
                ep
                    + "kind '"
                    + endpoint.kind()
                    + "' is not supported by the built endpoints (AC-5.10)");
            return;
          }
          if (endpoint.path() == null || endpoint.path().isBlank()) {
            violations.add(ep + "path is required (AC-5.4)");
            return;
          }
          PathTemplate template;
          try {
            template = PathTemplate.parse(endpoint.path());
          } catch (IllegalArgumentException e) {
            violations.add(ep + e.getMessage());
            return;
          }
          parsed.add(Map.entry(endpointName, endpoint));
          validateEndpoint(ep, endpoint, template, tenant, dataSources, violations);
        });

    // AC-5.6: no two endpoints of a tenant may match the same path with equal precedence.
    for (int i = 0; i < parsed.size(); i++) {
      for (int j = i + 1; j < parsed.size(); j++) {
        PathTemplate a = safeParse(parsed.get(i).getValue().path());
        PathTemplate b = safeParse(parsed.get(j).getValue().path());
        if (a != null && b != null && PathTemplate.canMatchSamePathWithEqualPrecedence(a, b)) {
          violations.add(
              prefix
                  + "endpoints '"
                  + parsed.get(i).getKey()
                  + "' and '"
                  + parsed.get(j).getKey()
                  + "' match the same path with equal precedence (AC-5.6)");
        }
      }
    }
  }

  private static PathTemplate safeParse(String path) {
    try {
      return PathTemplate.parse(path);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static void validateEndpoint(
      String ep,
      EndpointProperties endpoint,
      PathTemplate template,
      TenantProperties tenant,
      Map<String, DataSourceProperties> dataSources,
      List<String> violations) {
    Set<String> pathVariables = template.variableNames();
    if (endpoint.kind() == Kind.DOCUMENT || endpoint.kind() == Kind.COLLECTION) {
      // Feature 087 review (LOW-2): only document and collection endpoints bind path variables
      // into their queries, so only their path-template variable names are checked against the
      // contract's reserved names and the endpoint's own filter/sort variables.
      validatePathVariables(ep, endpoint, pathVariables, violations);
    }
    if (endpoint.query() != null
        && !endpoint.query().isBlank()
        && endpoint.kind() != Kind.COLLECTION) {
      // FR-EP-06 (feature 042): only a collection endpoint lists a configured query's results.
      violations.add(ep + "only a collection endpoint takes a query (FR-EP-06)");
    }
    validateFilterSort(ep, endpoint, violations);
    validateResolver(ep, endpoint, violations);
    if (endpoint.kind() == Kind.REDIRECT) {
      if (endpoint.location() == null || endpoint.location().isBlank()) {
        violations.add(ep + "a redirect endpoint requires a location template");
      } else {
        checkTemplateVariables(ep + "location", endpoint.location(), pathVariables, violations);
      }
      if (endpoint.status() != null && (endpoint.status() < 300 || endpoint.status() >= 400)) {
        violations.add(ep + "redirect status must be a 3xx status");
      }
    }
    if (endpoint.kind() == Kind.DOCUMENT || endpoint.kind() == Kind.COLLECTION) {
      // A collection endpoint is configured like a document endpoint (feature 022, FR-HTML-05):
      // the same resource template, describes mode and profile rules apply — unless it carries
      // its own query (FR-EP-06, feature 042), which lists the query's results instead of one
      // subject's members and needs no resource template.
      String kindName = endpoint.kind() == Kind.DOCUMENT ? "document" : "collection";
      boolean queryCollection =
          endpoint.kind() == Kind.COLLECTION
              && endpoint.query() != null
              && !endpoint.query().isBlank();
      // ADR 0121 (feature 093): a uri-parameter endpoint takes the resource URI from the request,
      // so it needs no resource URI template.
      if (!queryCollection
          && !usesUriParameter(endpoint)
          && (endpoint.resource() == null || endpoint.resource().isBlank())) {
        violations.add(ep + "a " + kindName + " endpoint requires a resource URI template");
      } else if (endpoint.resource() != null && !endpoint.resource().isBlank()) {
        checkTemplateVariables(ep + "resource", endpoint.resource(), pathVariables, violations);
      }
      if (endpoint.describes() != null
          && !endpoint.describes().equals("resource")
          && !endpoint.describes().equals("document-and-fragments")) {
        violations.add(ep + "describes must be 'resource' or 'document-and-fragments'");
      }
      Map<String, ProfileProperties> profiles = endpoint.profiles();
      if (endpoint.kind() == Kind.COLLECTION
          && !queryCollection
          && profiles != null
          && profiles.containsKey("list")) {
        // Otherwise the query catalog can fall back to the shipped list queries and satisfy the
        // repository's collection+list capture gate on a subject-bound collection (review F-1).
        violations.add(
            ep
                + "profile 'list' is only allowed on a collection endpoint with a non-blank query"
                + " (FR-EP-06)");
      }
      if (profiles != null && profiles.size() > 1) {
        if (endpoint.defaultProfile() == null) {
          violations.add(ep + "several profiles require a default-profile (AC-5.11)");
        } else if (!profiles.containsKey(endpoint.defaultProfile())) {
          violations.add(
              ep
                  + "default-profile '"
                  + endpoint.defaultProfile()
                  + "' is not one of the endpoint's profiles (AC-5.11)");
        }
      }
    }
    if (endpoint.kind() == Kind.STATIC) {
      if (endpoint.location() == null || endpoint.location().isBlank()) {
        violations.add(ep + "a static endpoint requires a location directory");
      }
    }
    String dataSource =
        endpoint.dataSource() != null ? endpoint.dataSource() : tenant.defaultDataSource();
    if (dataSource != null && !dataSources.containsKey(dataSource)) {
      violations.add(
          ep + "data source '" + dataSource + "' is not a configured data source (AC-5.7)");
    }
    if (dataSource == null
        && (endpoint.kind() == Kind.DOCUMENT || endpoint.kind() == Kind.COLLECTION)) {
      // ADR 0029, decision 5 (feature 073, ADR 0101): a document or collection endpoint fetches its
      // descriptions through the routing repository, so it must refer to one — its own data source
      // or the tenant's default. Every other kind answers without a repository.
      violations.add(
          ep
              + "a "
              + (endpoint.kind() == Kind.DOCUMENT ? "document" : "collection")
              + " endpoint requires a data source: name one with data-source or set the tenant's"
              + " default-data-source (ADR 0029, decision 5)");
    }
    if (!endpoint.dataSourcesPerLevel().isEmpty()) {
      validateDataSourcesPerLevel(ep, endpoint, tenant, dataSources, violations);
    }
  }

  /**
   * The per-level data-source routing of an endpoint (ADR 0116, work item B, option 2): only
   * document and collection endpoints route through the routing repository, so only they may carry
   * {@code data-sources-per-level}. Every level name must be a known access level (FR-AC-03), every
   * named source must be configured (AC-5.7), two keys may not normalize to the same level, and
   * every level of the tenant — its role-mapped levels plus PUBLIC, which anonymous callers always
   * have — must resolve to a source: the one named for the level, otherwise the endpoint's data
   * source or the tenant's default.
   */
  private static void validateDataSourcesPerLevel(
      String ep,
      EndpointProperties endpoint,
      TenantProperties tenant,
      Map<String, DataSourceProperties> dataSources,
      List<String> violations) {
    if (endpoint.kind() != Kind.DOCUMENT && endpoint.kind() != Kind.COLLECTION) {
      violations.add(
          ep
              + "data-sources-per-level is only allowed on a document or collection endpoint (ADR"
              + " 0116, work item B)");
    }
    Map<String, String> byLevel = new java.util.HashMap<>();
    endpoint
        .dataSourcesPerLevel()
        .forEach(
            (level, source) -> {
              String normalized =
                  level == null ? "" : level.trim().toUpperCase(java.util.Locale.ROOT);
              try {
                be.vlaanderen.omgeving.spiegel.model.AccessLevel.valueOf(normalized);
              } catch (IllegalArgumentException e) {
                violations.add(
                    ep
                        + "data-sources-per-level level '"
                        + level
                        + "' is not an access level (FR-AC-03)");
              }
              if (source == null || !dataSources.containsKey(source)) {
                violations.add(
                    ep
                        + "data source '"
                        + source
                        + "' of level '"
                        + level
                        + "' is not a configured data source (AC-5.7)");
              }
              if (byLevel.containsKey(normalized)) {
                violations.add(
                    ep
                        + "data-sources-per-level names level '"
                        + normalized
                        + "' twice (ADR 0116, work item B)");
              }
              byLevel.put(normalized, source);
            });
    Set<String> levels = new java.util.HashSet<>();
    levels.add("PUBLIC");
    if (tenant.accessLevels() != null) {
      tenant.accessLevels().values().stream()
          .filter(java.util.Objects::nonNull)
          .map(level -> level.trim().toUpperCase(java.util.Locale.ROOT))
          .forEach(levels::add);
    }
    for (String level : levels) {
      String resolved = byLevel.get(level);
      if (resolved == null) {
        resolved =
            endpoint.dataSource() != null ? endpoint.dataSource() : tenant.defaultDataSource();
      }
      if (resolved == null) {
        violations.add(
            ep
                + "resolves no data source for access level '"
                + level
                + "': name one in data-sources-per-level, with data-source or as the tenant's"
                + " default-data-source (ADR 0116, work item B)");
      }
    }
  }

  /**
   * The pattern of a filter or sort parameter name (AC-5.2): a letter, then letters, digits, {@code
   * _} or {@code -}.
   */
  private static final java.util.regex.Pattern FILTER_SORT_NAME =
      java.util.regex.Pattern.compile("[A-Za-z][A-Za-z0-9_-]*");

  /**
   * The conservative SPARQL variable-name pattern of a configured filter or sort {@code variable}
   * (AC-5.2): a letter or {@code _}, then letters, digits or {@code _}. The pattern keeps
   * configured names free of {@code :}, so the datatype-prefixed variable keys of feature 087
   * cannot collide with an existing variable key.
   */
  private static final java.util.regex.Pattern FILTER_SORT_VARIABLE =
      java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  /**
   * The query-collection contract's reserved variable names (ADR 0015, ADR 0069, ADR 0115): the
   * variables the handler and the SPARQL repository set or treat specially. A configured filter or
   * sort variable may not reuse one — doing so collides with the reserved binding. {@code sort} is
   * security-critical: the repository substitutes that placeholder textually and excludes it from
   * the parameterized substitution, so a filter value bound under that name would reach the query
   * text unescaped (feature 087 security review). The window variables are derived by the
   * repository and would silently overwrite a colliding filter binding.
   */
  private static final Set<String> RESERVED_VARIABLES =
      Set.of(
          "resource",
          "collection",
          "page",
          "pageSize",
          "search",
          "sort",
          "document",
          "describes",
          "listLimit",
          "listOffset",
          "pageSizeLimit",
          "hasMoreLimit",
          "hasMoreOffset",
          "countCeiling");

  /**
   * The list-request contract names (ADR 0015, decision 3) that a path-template variable of a
   * document or collection endpoint may not take (feature 087 second review, LOW-5 follow-up):
   * {@code property} and {@code inverse} carry the {@code _property} and {@code _inverse} request
   * parameter values, which the handler sets only after the tenant's large-properties and
   * inverse-properties policy checks, and which the SPARQL side reads to select the list query
   * templates. A path segment under one of these names survives in the request's variable map
   * whenever the parameter is absent or bare — a bare {@code _inverse} overview, for instance — so
   * it would hijack the template selection and bypass the policy checks. Unlike the reserved names
   * above, these are not refused as filter or sort variables: a filter key always carries its
   * datatype prefix and a query collection's own query wins over the shipped list templates, so a
   * filter or sort variable named {@code property} or {@code inverse} collides with nothing.
   */
  private static final Set<String> LIST_REQUEST_VARIABLES = Set.of("property", "inverse");

  /** The closed set of filter datatypes (ADR 0115). */
  private static final Set<String> FILTER_DATATYPES = Set.of("string", "integer", "date", "iri");

  /** The closed set of sort directions (ADR 0115). */
  private static final Set<String> SORT_DIRECTIONS = Set.of("asc", "desc");

  /**
   * Validates the optional {@code filter-sort} group of an endpoint (FR-EP-06, feature 087, ADR
   * 0115). The group is accepted only on a {@code collection} endpoint with a non-blank {@code
   * query} — on any other kind, and on a subject-bound collection, the configuration is refused
   * (AC-5.1). Filter and sort names match {@code [A-Za-z][A-Za-z0-9_-]*} and do not collide; every
   * filter and sort declares a {@code variable} matching a conservative SPARQL variable-name
   * pattern; {@code datatype} is one of {@code string}, {@code integer}, {@code date} or {@code
   * iri}; {@code direction} is {@code asc} or {@code desc}; and {@code default-sort} is required
   * when {@code sorts} is configured, naming a configured sort (AC-5.2).
   */
  private static void validateFilterSort(
      String ep, EndpointProperties endpoint, List<String> violations) {
    FilterSortProperties filterSort = endpoint.filterSort();
    if (filterSort == null) {
      return;
    }
    boolean queryCollection =
        endpoint.kind() == Kind.COLLECTION
            && endpoint.query() != null
            && !endpoint.query().isBlank();
    if (!queryCollection) {
      violations.add(
          ep
              + "filter-sort is only allowed on a collection endpoint with a non-blank query"
              + " (FR-EP-06, AC-5.1)");
      return;
    }
    filterSort
        .filters()
        .forEach(
            (name, filter) -> {
              if (name == null || !FILTER_SORT_NAME.matcher(name).matches()) {
                violations.add(
                    ep
                        + "filter name '"
                        + name
                        + "' does not match [A-Za-z][A-Za-z0-9_-]* (AC-5.2)");
              }
              if (filter == null || filter.variable() == null || filter.variable().isBlank()) {
                violations.add(ep + "filter '" + name + "' has no variable (AC-5.2)");
              } else if (!FILTER_SORT_VARIABLE.matcher(filter.variable()).matches()) {
                violations.add(
                    ep
                        + "filter '"
                        + name
                        + "' has an invalid variable '"
                        + filter.variable()
                        + "' (AC-5.2)");
              } else if (RESERVED_VARIABLES.contains(filter.variable())) {
                // Security (feature 087 review): a filter value bound under a reserved contract
                // variable collides with the reserved binding — under 'sort' it would bypass the
                // parameterized substitution and reach the query text unescaped.
                violations.add(
                    ep
                        + "filter '"
                        + name
                        + "' uses the reserved variable '"
                        + filter.variable()
                        + "': filter and sort variables may not reuse the query-collection"
                        + " contract's reserved names (AC-5.2)");
              } else if (filterSort.filters().entrySet().stream()
                  .anyMatch(
                      other ->
                          !other.getKey().equals(name)
                              && other.getValue() != null
                              && filter.variable().equals(other.getValue().variable()))) {
                // Correctness (feature 087 review, LOW-3): two filters declaring the same
                // variable bind the same SPARQL variable — one value would silently overwrite
                // the other, and a client that asked for two filters would get one. Mirrors the
                // filter/sort sharing refusal on the sort side.
                violations.add(
                    ep
                        + "filter '"
                        + name
                        + "' uses variable '"
                        + filter.variable()
                        + "' that another filter also uses: two filters may not share a variable"
                        + " name (AC-5.2)");
              }
              if (filter != null
                  && filter.datatype() != null
                  && !FILTER_DATATYPES.contains(filter.datatype())) {
                violations.add(
                    ep
                        + "filter '"
                        + name
                        + "' has unsupported datatype '"
                        + filter.datatype()
                        + "': only string, integer, date and iri are supported (AC-5.2)");
              }
            });
    filterSort
        .sorts()
        .forEach(
            (name, sort) -> {
              if (name == null || !FILTER_SORT_NAME.matcher(name).matches()) {
                violations.add(
                    ep + "sort name '" + name + "' does not match [A-Za-z][A-Za-z0-9_-]* (AC-5.2)");
              }
              if (filterSort.filters().containsKey(name)) {
                violations.add(
                    ep + "name '" + name + "' is both a filter and a sort name (AC-5.2)");
              }
              if (sort == null || sort.variable() == null || sort.variable().isBlank()) {
                violations.add(ep + "sort '" + name + "' has no variable (AC-5.2)");
              } else if (!FILTER_SORT_VARIABLE.matcher(sort.variable()).matches()) {
                violations.add(
                    ep
                        + "sort '"
                        + name
                        + "' has an invalid variable '"
                        + sort.variable()
                        + "' (AC-5.2)");
              } else if (RESERVED_VARIABLES.contains(sort.variable())) {
                violations.add(
                    ep
                        + "sort '"
                        + name
                        + "' uses the reserved variable '"
                        + sort.variable()
                        + "': filter and sort variables may not reuse the query-collection"
                        + " contract's reserved names (AC-5.2)");
              } else if (filterSort.filters().values().stream()
                  .anyMatch(
                      filter -> filter != null && sort.variable().equals(filter.variable()))) {
                // Correctness (feature 087 review): a filter variable and a sort variable with the
                // same name are the same SPARQL variable, so the sort clause's variable would be
                // re-substituted by the parameterized substitution (sorting by the filter
                // constant). The ambiguous configuration is refused.
                violations.add(
                    ep
                        + "sort '"
                        + name
                        + "' uses variable '"
                        + sort.variable()
                        + "' that a filter also uses: a filter and a sort variable may not share a"
                        + " name (AC-5.2)");
              }
              if (sort != null
                  && sort.direction() != null
                  && !SORT_DIRECTIONS.contains(sort.direction())) {
                violations.add(
                    ep
                        + "sort '"
                        + name
                        + "' has unsupported direction '"
                        + sort.direction()
                        + "': only asc and desc are supported (AC-5.2)");
              }
            });
    String defaultSort = filterSort.defaultSort();
    boolean hasDefaultSort = defaultSort != null && !defaultSort.isBlank();
    if (!filterSort.sorts().isEmpty() && !hasDefaultSort) {
      violations.add(ep + "sorts are configured but default-sort is required (AC-5.2)");
    }
    if (hasDefaultSort && !filterSort.sorts().containsKey(defaultSort)) {
      // AC-5.2 (feature 087 review low): a default-sort must name a configured sort — with no
      // sorts configured, any default-sort is a dangling reference and is refused.
      violations.add(
          ep
              + "default-sort '"
              + defaultSort
              + "' is not one of the endpoint's configured sorts (AC-5.2)");
    }
  }

  /**
   * Feature 087 review (LOW-2, LOW-5 follow-up): a path-template variable of a document or
   * collection endpoint lands in the request's variable map under its own name, with the
   * client-controlled path segment as its value, and those variables are bound into the endpoint's
   * queries. Such a name may not reuse a reserved contract name — under {@code sort} the segment
   * would reach the repository's textual sort-clause substitution (the route feature 087
   * introduced; before, the key was bound as an IRI term through the parameterized substitution),
   * and under any other reserved name it would overwrite the contract binding the handler or
   * repository sets. Neither may it take a list-request contract name ({@code property}, {@code
   * inverse}): the handler sets those keys only from the {@code _property}/ {@code _inverse}
   * request parameters, after the tenant's policy checks, and the SPARQL side reads them to select
   * the list query templates, so a path segment under one of these names survives whenever the
   * parameter is absent or bare — hijacking the template selection and bypassing the policy checks.
   * Neither may it share a name with the endpoint's own filter or sort variable: both would bind
   * the same SPARQL variable, one value silently overwriting the other, and a sort clause's
   * variable would be re-substituted by the parameterized substitution with the client-controlled
   * segment. Only document and collection endpoints bind path variables into queries, so the rule
   * scopes to them. No configuration in this repository — the shipped application.yml and every
   * test configuration — uses a colliding name, so the rule refuses no currently valid
   * configuration.
   */
  private static void validatePathVariables(
      String ep, EndpointProperties endpoint, Set<String> pathVariables, List<String> violations) {
    pathVariables.forEach(
        name -> {
          if (RESERVED_VARIABLES.contains(name)) {
            violations.add(
                ep
                    + "path variable '{"
                    + name
                    + "}' reuses the reserved contract name '"
                    + name
                    + "': a path-template variable may not take a reserved name (ADR 0115,"
                    + " feature 087 review LOW-2)");
          } else if (LIST_REQUEST_VARIABLES.contains(name)) {
            violations.add(
                ep
                    + "path variable '{"
                    + name
                    + "}' reuses the list-request contract name '"
                    + name
                    + "': a path segment under that name survives in the request's variable map"
                    + " whenever the _"
                    + name
                    + " parameter is absent or bare, hijacks the list query template selection and"
                    + " bypasses the tenant's policy checks (ADR 0115, feature 087 review LOW-5"
                    + " follow-up)");
          }
        });
    FilterSortProperties filterSort = endpoint.filterSort();
    if (filterSort == null) {
      return;
    }
    Set<String> configuredVariables = new java.util.TreeSet<>();
    filterSort
        .filters()
        .forEach(
            (name, filter) -> {
              if (filter != null && filter.variable() != null && !filter.variable().isBlank()) {
                configuredVariables.add(filter.variable());
              }
            });
    filterSort
        .sorts()
        .forEach(
            (name, sort) -> {
              if (sort != null && sort.variable() != null && !sort.variable().isBlank()) {
                configuredVariables.add(sort.variable());
              }
            });
    pathVariables.forEach(
        name -> {
          if (configuredVariables.contains(name)) {
            violations.add(
                ep
                    + "path variable '{"
                    + name
                    + "}' shares its name with a configured filter or sort variable: the path"
                    + " segment and the filter value or sort clause would bind the same SPARQL"
                    + " variable (ADR 0115, feature 087 review LOW-2)");
          }
        });
  }

  private static void checkTemplateVariables(
      String what, String template, Set<String> pathVariables, List<String> violations) {
    for (String variable : templateVariablesOf(template)) {
      if (!pathVariables.contains(variable) && !variable.equals("base")) {
        violations.add(
            what + " uses variable {" + variable + "} that the endpoint's path does not declare");
      }
    }
  }

  private static Set<String> templateVariablesOf(String template) {
    Set<String> names = new java.util.TreeSet<>();
    int from = 0;
    while (true) {
      int open = template.indexOf('{', from);
      if (open < 0) {
        break;
      }
      int close = template.indexOf('}', open);
      if (close < 0) {
        break;
      }
      String inner = template.substring(open + 1, close);
      if (inner.startsWith("*")) {
        inner = inner.substring(1);
      }
      int colon = inner.indexOf(':');
      names.add(colon < 0 ? inner : inner.substring(0, colon));
      from = close + 1;
    }
    return names;
  }

  /**
   * Validates the resource-URI resolver of an endpoint (ADR 0121, feature 093, AC-8.1-8.3). The
   * resolver is valid only on document and collection endpoints; {@code uri-parameter} requires a
   * fixed path without variables and a non-empty {@code accept} allowlist of absolute http(s) URIs
   * with a host; {@code accept} on any other resolver is refused. {@code data-lookup} is refused
   * for now: it follows in ADR 0121's phase 2, and refusing it now prevents a configuration that
   * would silently do nothing. The http-only-when-the-tenant-base-is-http rule of ADR 0121 decision
   * 3 is enforced by the resolver at request time, where the tenant base is known.
   */
  private static void validateResolver(
      String ep, EndpointProperties endpoint, List<String> violations) {
    String resolver = endpoint.resolver();
    java.util.List<String> accept = endpoint.accept();
    boolean hasAccept = accept != null && !accept.isEmpty();
    if (resolver == null || resolver.isBlank()) {
      if (hasAccept) {
        violations.add(ep + "accept requires resolver uri-parameter (ADR 0121)");
      }
      return;
    }
    String name = resolver.trim().toUpperCase(java.util.Locale.ROOT).replace('-', '_');
    if (!java.util.Set.of("PATH_TEMPLATE", "URI_PARAMETER", "DATA_LOOKUP").contains(name)) {
      violations.add(ep + "unknown resolver '" + resolver + "' (ADR 0121, AC-8.1)");
      return;
    }
    if (endpoint.kind() != Kind.DOCUMENT && endpoint.kind() != Kind.COLLECTION) {
      violations.add(
          ep + "resolver is only valid on document and collection endpoints (ADR 0121, AC-8.1)");
      return;
    }
    if (name.equals("DATA_LOOKUP")) {
      violations.add(ep + "resolver data-lookup is not implemented yet (ADR 0121, phase 2)");
      return;
    }
    if (name.equals("URI_PARAMETER")) {
      if (endpoint.path() != null && endpoint.path().contains("{")) {
        violations.add(
            ep + "resolver uri-parameter requires a fixed path without variables (AC-8.2)");
      }
      if (!hasAccept) {
        violations.add(
            ep + "resolver uri-parameter requires a non-empty accept allowlist (AC-8.2)");
      } else {
        for (String prefix : accept) {
          try {
            java.net.URI uri = java.net.URI.create(prefix);
            String scheme = uri.getScheme();
            if (uri.getHost() == null
                || scheme == null
                || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))) {
              violations.add(
                  ep
                      + "accept prefix '"
                      + prefix
                      + "' must be an absolute http(s) URI with a host (AC-8.3)");
            }
          } catch (IllegalArgumentException e) {
            violations.add(ep + "accept prefix '" + prefix + "' is not a valid URI (AC-8.3)");
          }
        }
      }
    } else if (hasAccept) {
      violations.add(ep + "accept requires resolver uri-parameter (ADR 0121)");
    }
  }

  /** Whether the endpoint resolves its resource URI from the {@code uri} parameter (ADR 0121). */
  private static boolean usesUriParameter(EndpointProperties endpoint) {
    return endpoint.resolver() != null
        && endpoint
            .resolver()
            .trim()
            .toUpperCase(java.util.Locale.ROOT)
            .replace('-', '_')
            .equals("URI_PARAMETER");
  }
}
