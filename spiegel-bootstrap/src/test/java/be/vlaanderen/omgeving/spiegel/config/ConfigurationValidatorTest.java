package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.config.ConfigurationValidator.QueryRoute;
import be.vlaanderen.omgeving.spiegel.config.EndpointProperties.Kind;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ConfigurationValidatorTest {

  private static final DataSourceProperties SPARQL_STORE =
      new DataSourceProperties(
          "sparql",
          URI.create("https://example.org/sparql"),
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

  private static EndpointProperties redirect(String path, String location) {
    return new EndpointProperties(
        Kind.REDIRECT, path, location, 303, null, null, null, null, null, null, null, null, null);
  }

  private static EndpointProperties document(String path, String resource) {
    return new EndpointProperties(
        Kind.DOCUMENT, path, null, null, resource, null, null, null, null, null, null, null, null);
  }

  private static EndpointProperties staticEndpoint(String path, String location) {
    return new EndpointProperties(
        Kind.STATIC, path, location, null, null, null, null, null, null, null, null, null, null);
  }

  private static TenantProperties tenant(Map<String, EndpointProperties> endpoints) {
    return tenant(endpoints, null);
  }

  private static TenantProperties tenant(
      Map<String, EndpointProperties> endpoints, String jsonLdContext) {
    return tenant(endpoints, jsonLdContext, null, null);
  }

  private static TenantProperties tenant(
      Map<String, EndpointProperties> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      Integer pageSize) {
    return tenant(endpoints, jsonLdContext, largeProperties, null, pageSize);
  }

  private static TenantProperties tenant(
      Map<String, EndpointProperties> endpoints,
      String jsonLdContext,
      List<String> largeProperties,
      List<String> inverseProperties,
      Integer pageSize) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        "store",
        endpoints,
        jsonLdContext,
        largeProperties,
        inverseProperties,
        pageSize,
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
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private static SpiegelProperties properties(TenantProperties tenant) {
    return new SpiegelProperties(
        Map.of("store", SPARQL_STORE), Map.of("example", tenant), List.of(), null, null);
  }

  /** A tenant without a default data source, so an endpoint that names none refers to no source. */
  private static TenantProperties tenantWithoutDefaultDataSource(
      Map<String, EndpointProperties> endpoints) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        null,
        endpoints,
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

  @Test
  void validConfigurationPasses() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "id", redirect("/id/{concept}/{id}", "/doc/{concept}/{id}"),
                    "doc", document("/doc/{concept}/{id}", "{base}/id/{concept}/{id}"))));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  @Test
  void tenantWithoutEndpointsGetsDefaultsThatPass() {
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of())))).isEmpty();
  }

  @Test
  void endpointWithoutPathIsRefused() {
    SpiegelProperties props =
        properties(tenant(Map.of("broken", redirect(null, "/doc/{concept}/{id}"))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("endpoint 'broken'") && v.contains("path is required"));
  }

  @Test
  void patternThatDoesNotCompileIsRefused() {
    SpiegelProperties props =
        properties(tenant(Map.of("doc", document("/doc/{id:[}", "{base}/id/{id}"))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("does not compile"));
  }

  @Test
  void levelCredentialKeyWithAnUnknownLevelIsRefused() {
    DataSourceProperties storeWithBadLevel =
        new DataSourceProperties(
            "sparql",
            URI.create("https://example.org/sparql"),
            null,
            null,
            Map.of("NOT_A_LEVEL", "some-key"),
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
    SpiegelProperties props =
        new SpiegelProperties(
            Map.of("store", storeWithBadLevel),
            Map.of("example", tenant(Map.of())),
            List.of(),
            null,
            null);
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("level-credential-key 'NOT_A_LEVEL'") && v.contains("FR-AC-03"));
  }

  @Test
  void levelCredentialKeyWithAValidLevelIsAccepted() {
    DataSourceProperties storeWithLevel =
        new DataSourceProperties(
            "sparql",
            URI.create("https://example.org/sparql"),
            "default-key",
            null,
            Map.of("INTERNAL", "internal-key"),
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
    SpiegelProperties props =
        new SpiegelProperties(
            Map.of("store", storeWithLevel),
            Map.of("example", tenant(Map.of())),
            List.of(),
            null,
            null);
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  @Test
  void unknownDataSourceIsRefused() {
    TenantProperties tenant =
        new TenantProperties(
            URI.create("https://data.example.org"),
            null,
            "missing",
            Map.of("doc", document("/doc/{id}", "{base}/id/{id}")),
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
    assertThat(ConfigurationValidator.validate(properties(tenant)))
        .anyMatch(v -> v.contains("default-data-source 'missing'") && v.contains("AC-5.7"));
  }

  @Test
  void endpointNamingUnknownDataSourceIsRefused() {
    EndpointProperties doc =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{id}",
            null,
            null,
            "{base}/id/{id}",
            "missing",
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", doc)))))
        .anyMatch(v -> v.contains("data source 'missing'") && v.contains("AC-5.7"));
  }

  @Test
  void aDocumentEndpointWithoutAnyDataSourceIsRefused() {
    // ADR 0029, decision 5 (feature 073, ADR 0101): a document endpoint fetches its descriptions
    // through the routing repository, so it must refer to a data source — its own or the tenant's
    // default.
    assertThat(
            ConfigurationValidator.validate(
                properties(
                    tenantWithoutDefaultDataSource(
                        Map.of("doc", document("/doc/{id}", "{base}/id/{id}"))))))
        .anyMatch(v -> v.contains("requires a data source") && v.contains("ADR 0029"));
  }

  @Test
  void aCollectionEndpointWithoutAnyDataSourceIsRefused() {
    EndpointProperties collection =
        new EndpointProperties(
            Kind.COLLECTION,
            "/collection/{id}",
            null,
            null,
            "{base}/id/{id}",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    assertThat(
            ConfigurationValidator.validate(
                properties(tenantWithoutDefaultDataSource(Map.of("collection", collection)))))
        .anyMatch(v -> v.contains("requires a data source") && v.contains("ADR 0029"));
  }

  @Test
  void anEndpointOfAnotherKindWithoutAnyDataSourceIsNotRefused() {
    // Only the document and collection endpoints route through the repository; a redirect endpoint
    // answers without one, so a tenant without a default data source keeps its redirects.
    assertThat(
            ConfigurationValidator.validate(
                properties(
                    tenantWithoutDefaultDataSource(
                        Map.of("id", redirect("/id/{concept}/{id}", "/doc/{concept}/{id}"))))))
        .isEmpty();
  }

  @Test
  void severalTenantsRequireMatchOnEach() {
    TenantProperties withMatch =
        new TenantProperties(
            URI.create("https://a.example.org"),
            new TenantProperties.Match("a.example.org", null),
            "store",
            Map.of(),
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
    TenantProperties withoutMatch = tenant(Map.of());
    SpiegelProperties props =
        new SpiegelProperties(
            Map.of("store", SPARQL_STORE),
            Map.of("a", withMatch, "b", withoutMatch),
            List.of(),
            null,
            null);
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("tenant 'b' has no match") && v.contains("AC-5.9"));
  }

  @Test
  void singleTenantNeedsNoMatch() {
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of())))).isEmpty();
  }

  @Test
  void collectionEndpointWithoutResourceTemplateIsRefused() {
    // Feature 022 (FR-HTML-05): COLLECTION is a built kind now, configured like a document
    // endpoint — a resource URI template is required.
    EndpointProperties collection =
        new EndpointProperties(
            Kind.COLLECTION,
            "/collection/{concept}/{id}",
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
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("a collection endpoint requires a resource URI template"));
  }

  @Test
  void validCollectionEndpointPasses() {
    EndpointProperties collection =
        new EndpointProperties(
            Kind.COLLECTION,
            "/collection/{concept}/{id}",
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
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .isEmpty();
  }

  @Test
  void queryCollectionWithoutResourceTemplatePasses() {
    // FR-EP-06 (feature 042): a collection endpoint with its own query lists the query's results
    // and needs no resource URI template.
    EndpointProperties collection =
        new EndpointProperties(
            Kind.COLLECTION,
            "/collection/all",
            null,
            null,
            null,
            null,
            null,
            null,
            "CONSTRUCT { ?collection ?p ?o } WHERE { ?s ?p ?o }",
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .isEmpty();
  }

  @Test
  void queryOnADocumentEndpointIsRefused() {
    // FR-EP-06 (feature 042): only a collection endpoint lists a configured query's results.
    EndpointProperties document =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{id}",
            null,
            null,
            "{base}/id/{id}",
            null,
            null,
            null,
            "CONSTRUCT { ?resource ?p ?o } WHERE { ?resource ?p ?o }",
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", document)))))
        .anyMatch(v -> v.contains("only a collection endpoint takes a query"));
  }

  /** A query collection endpoint carrying the given filter-sort group (feature 087). */
  private static EndpointProperties queryCollection(FilterSortProperties filterSort) {
    return queryCollection("/collection/all", filterSort);
  }

  /** A query collection endpoint on the given path carrying the given filter-sort group. */
  private static EndpointProperties queryCollection(String path, FilterSortProperties filterSort) {
    return new EndpointProperties(
        Kind.COLLECTION,
        path,
        null,
        null,
        null,
        null,
        null,
        null,
        "CONSTRUCT { ?collection ?p ?o } WHERE { ?s ?p ?o }",
        null,
        filterSort,
        null,
        null);
  }

  private static FilterSortProperties filterSort(
      Map<String, FilterProperties> filters,
      Map<String, SortProperties> sorts,
      String defaultSort) {
    // Feature 098 (ADR 0126): searchEnabled appended at the END of the record — false here, so
    // every existing call site keeps its meaning; the search-enabled tests use the overload below.
    return new FilterSortProperties(filters, sorts, defaultSort, false);
  }

  private static FilterSortProperties filterSort(
      Map<String, FilterProperties> filters,
      Map<String, SortProperties> sorts,
      String defaultSort,
      boolean searchEnabled) {
    return new FilterSortProperties(filters, sorts, defaultSort, searchEnabled);
  }

  @Test
  void filterSortOnAQueryCollectionPasses() {
    // FR-EP-06 (feature 087, AC-5.1/5.2): a query collection may declare its filters and sorts.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of(
                    "year", new FilterProperties("year", "integer", null),
                    "substance", new FilterProperties("substance", "iri", null)),
                Map.of("date", new SortProperties("date", "desc", null)),
                "date"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .isEmpty();
  }

  @Test
  void filterSortOnADocumentEndpointIsRefused() {
    // AC-5.1: the group is valid only on a collection endpoint with a non-blank query.
    EndpointProperties document =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{id}",
            null,
            null,
            "{base}/id/{id}",
            null,
            null,
            null,
            null,
            null,
            filterSort(
                Map.of("year", new FilterProperties("year", "integer", null)), Map.of(), null),
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", document)))))
        .anyMatch(v -> v.contains("filter-sort") && v.contains("AC-5.1"));
  }

  @Test
  void filterSortOnASubjectBoundCollectionIsRefused() {
    // AC-5.1: a subject-bound collection has no query, so the group is refused there too.
    EndpointProperties collection =
        new EndpointProperties(
            Kind.COLLECTION,
            "/collection/{concept}/{id}",
            null,
            null,
            "{base}/id/{concept}/{id}",
            null,
            null,
            null,
            null,
            null,
            filterSort(
                Map.of("year", new FilterProperties("year", "integer", null)), Map.of(), null),
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("filter-sort") && v.contains("AC-5.1"));
  }

  @Test
  void aFilterWithoutVariableIsRefused() {
    // AC-5.2: every filter declares the query variable its value binds to.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("year", new FilterProperties(null, "integer", null)), Map.of(), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("filter 'year'") && v.contains("no variable"));
  }

  @Test
  void aFilterWithABadDatatypeIsRefused() {
    // AC-5.2: datatype is one of string, integer, date, iri.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("year", new FilterProperties("year", "decimal", null)), Map.of(), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("filter 'year'") && v.contains("datatype"));
  }

  @Test
  void aSortWithABadDirectionIsRefused() {
    // AC-5.2: direction is one of asc, desc.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of(), Map.of("date", new SortProperties("date", "sideways", null)), "date"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("sort 'date'") && v.contains("direction"));
  }

  @Test
  void sortsWithoutDefaultSortAreRefused() {
    // AC-5.2: default-sort is required when sorts are configured, so an effective sort always
    // exists for the ?sort placeholder.
    EndpointProperties collection =
        queryCollection(
            filterSort(Map.of(), Map.of("date", new SortProperties("date", "desc", null)), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("default-sort"));
  }

  @Test
  void anUnknownDefaultSortIsRefused() {
    // AC-5.2: default-sort names a configured sort.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of(), Map.of("date", new SortProperties("date", "desc", null)), "label"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("default-sort 'label'"));
  }

  @Test
  void aFilterWithAnInvalidVariableNameIsRefused() {
    // AC-5.2: the variable matches a conservative SPARQL variable-name pattern (no ':').
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("year", new FilterProperties("year:x", "integer", null)), Map.of(), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("filter 'year'") && v.contains("invalid variable"));
  }

  @Test
  void aFilterWithAnInvalidParameterNameIsRefused() {
    // AC-5.2: filter and sort names match [A-Za-z][A-Za-z0-9_-]*.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("1year", new FilterProperties("year", "integer", null)), Map.of(), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("filter name '1year'"));
  }

  @Test
  void aNameCollidingBetweenFilterAndSortIsRefused() {
    // AC-5.2: filter and sort names do not collide.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("date", new FilterProperties("date", "date", null)),
                Map.of("date", new SortProperties("date", "desc", null)),
                "date"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("both a filter and a sort name"));
  }

  @Test
  void aFilterWithTheReservedSortVariableIsRefused() {
    // Security (feature 087 review, HIGH): the reserved 'sort' placeholder variable must not be
    // configurable as a filter variable — a filter value bound under that name would bypass the
    // parameterized substitution and be spliced into the query text unescaped.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("year", new FilterProperties("sort", "integer", null)), Map.of(), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("filter 'year'") && v.contains("reserved"));
  }

  @Test
  void aSortWithTheReservedSortVariableIsRefused() {
    // Security (feature 087 review, HIGH): a sort field may not use the reserved 'sort' variable
    // either — its clause is built from the configured variable and substituted textually.
    EndpointProperties collection =
        queryCollection(
            filterSort(Map.of(), Map.of("date", new SortProperties("sort", "desc", null)), "date"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("sort 'date'") && v.contains("reserved"));
  }

  @Test
  void aFilterWithAReservedContractVariableIsRefused() {
    // Security/correctness (feature 087 review): the other query-collection contract variables are
    // reserved too — reusing one collides with the handler/repository-set binding.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("year", new FilterProperties("page", "integer", null)), Map.of(), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("filter 'year'") && v.contains("reserved"));
  }

  @Test
  void aFilterAndSortSharingAVariableNameIsRefused() {
    // Correctness (feature 087 review): a filter variable and a sort variable with the same name
    // are the same SPARQL variable, so the sort clause's variable would be re-substituted by the
    // parameterized substitution (sorting by the filter constant) — refuse the ambiguous config.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("onDate", new FilterProperties("date", "date", null)),
                Map.of("byDate", new SortProperties("date", "desc", null)),
                "byDate"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("sort 'byDate'") && v.contains("share a name"));
  }

  @Test
  void aDefaultSortWithoutSortsIsRefused() {
    // AC-5.2 (feature 087 review low): a default-sort that names no configured sort is dangling —
    // with no sorts configured, any default-sort is refused.
    EndpointProperties collection = queryCollection(filterSort(Map.of(), Map.of(), "date"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("default-sort 'date'"));
  }

  @Test
  void aPathVariableNamedSortIsRefused() {
    // Security (feature 087 review, LOW-2, route a): a path-template variable lands in the
    // request's variable map under its own name, with the client-controlled path segment as its
    // value. Named 'sort', that key reaches the repository's textual sort-clause substitution —
    // the route feature 087 introduced — so a segment shaped like a clause (?x, DESC(?x)) would
    // be spliced into the query's ORDER BY ?sort placeholder.
    EndpointProperties collection =
        queryCollection(
            "/collection/{sort}",
            filterSort(
                Map.of("year", new FilterProperties("year", "integer", null)), Map.of(), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("path variable '{sort}'") && v.contains("reserved"));
  }

  @Test
  void aPathVariableWithAReservedContractNameIsRefused() {
    // Security/correctness (feature 087 review, LOW-2): the other contract names are reserved
    // for path variables too — a path segment under such a name would overwrite the binding the
    // handler or repository sets (here 'page' on a document endpoint, which binds path variables
    // into its queries like a collection endpoint does).
    EndpointProperties document =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{page}",
            null,
            null,
            "{base}/id/{page}",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", document)))))
        .anyMatch(v -> v.contains("path variable '{page}'") && v.contains("reserved"));
  }

  @Test
  void aPathVariableSharingASortVariableIsRefused() {
    // Security (feature 087 review, LOW-2, route b): the spliced sort clause's variable would be
    // re-substituted by the parameterized substitution with the client-controlled path segment —
    // ORDER BY DESC(?date) would sort by the segment's constant instead of the members' date.
    EndpointProperties collection =
        queryCollection(
            "/collection/{date}",
            filterSort(
                Map.of("year", new FilterProperties("year", "integer", null)),
                Map.of("byDate", new SortProperties("date", "desc", null)),
                "byDate"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("path variable '{date}'") && v.contains("filter or sort"));
  }

  @Test
  void aPathVariableSharingAFilterVariableIsRefused() {
    // Correctness (feature 087 review, LOW-2): the path segment and the filter value would bind
    // the same SPARQL variable, one value silently overwriting the other.
    EndpointProperties collection =
        queryCollection(
            "/collection/{year}",
            filterSort(
                Map.of("year", new FilterProperties("year", "integer", null)), Map.of(), null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("path variable '{year}'") && v.contains("filter or sort"));
  }

  @Test
  void nonCollidingPathVariablesKeepPassing() {
    // Compatibility (feature 087 review, LOW-2): path variables that collide with neither the
    // reserved contract names nor the endpoint's filter/sort variables stay valid — no
    // configuration in this repository (the shipped application.yml and every test
    // configuration) uses a colliding name, so the rule refuses no currently valid configuration.
    EndpointProperties collection =
        queryCollection(
            "/collection/{concept}/{id}",
            filterSort(
                Map.of("year", new FilterProperties("year", "integer", null)),
                Map.of("byDate", new SortProperties("date", "desc", null)),
                "byDate"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .isEmpty();
  }

  @Test
  void aPathVariableNamedPropertyIsRefused() {
    // Security (feature 087 second review, LOW-5 follow-up): a path segment under the name
    // 'property' survives in the request's variable map whenever the _property parameter is
    // absent — on a bare _inverse request, for instance — where ListQueries.queriesFor reads it
    // and selects the property-list templates instead of the incoming-predicates overview, while
    // the tenant's large-properties policy check never sees the segment (it inspects only the
    // request parameter).
    EndpointProperties document =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{property}/{id}",
            null,
            null,
            "{base}/id/{property}/{id}",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", document)))))
        .anyMatch(v -> v.contains("path variable '{property}'") && v.contains("list-request"));
  }

  @Test
  void aPathVariableNamedInverseIsRefused() {
    // Security (feature 087 second review, LOW-5 follow-up): symmetric to 'property' — on a bare
    // _inverse request the segment survives under 'inverse' and queriesFor selects the inverse
    // list templates instead of the overview, the inverse-properties policy check never seeing
    // the segment.
    EndpointProperties document =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{inverse}/{id}",
            null,
            null,
            "{base}/id/{inverse}/{id}",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", document)))))
        .anyMatch(v -> v.contains("path variable '{inverse}'") && v.contains("list-request"));
  }

  @Test
  void aPathVariableNamedPropertyOnACollectionIsRefused() {
    // Scope (feature 087 second review, LOW-5 follow-up): the reservation covers collection
    // endpoints too — the only other kind that binds path variables into queries — so a subject-
    // bound collection that comes to serve the profile 'list' cannot be hijacked either.
    EndpointProperties collection = queryCollection("/collection/{property}", null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("path variable '{property}'") && v.contains("list-request"));
  }

  @Test
  void aPathVariableNamedInverseOnACollectionIsRefused() {
    // Scope (feature 087 second review, LOW-5 follow-up): symmetric to 'property' on a collection
    // endpoint.
    EndpointProperties collection = queryCollection("/collection/{inverse}", null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("path variable '{inverse}'") && v.contains("list-request"));
  }

  @Test
  void aCollidingListRequestPathVariableFailsTheBoot() {
    // Startup gate (feature 087 second review, LOW-5 follow-up): the validator is a Spring
    // component whose constructor stops start-up on any violation (AC-5.4), so a document endpoint
    // whose path names a list-request contract variable cannot boot — no request can ever reach
    // the handler with a path segment under 'property' or 'inverse', and the list template
    // selection and the policy checks cannot be hijacked through one.
    EndpointProperties document =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{property}/{id}",
            null,
            null,
            "{base}/id/{property}/{id}",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    SpiegelProperties props = properties(tenant(Map.of("doc", document)));
    assertThatThrownBy(() -> new ConfigurationValidator(props))
        .isInstanceOf(InvalidConfigurationException.class)
        .hasMessageContaining("path variable '{property}'");
  }

  @Test
  void aDocumentEndpointWithPolicyListsAndNonCollidingPathVariablesKeepPassing() {
    // Compatibility (feature 087 second review, LOW-5 follow-up): the shipped document endpoint
    // shape, with the tenant's large-properties and inverse-properties lists configured, stays
    // valid — the reservation refuses no configuration in this repository.
    EndpointProperties document = document("/doc/{concept}/{id}", "{base}/id/{concept}/{id}");
    assertThat(
            ConfigurationValidator.validate(
                properties(
                    tenant(
                        Map.of("doc", document),
                        null,
                        List.of("co:element"),
                        List.of("imjv:stof"),
                        null))))
        .isEmpty();
  }

  @Test
  void filterAndSortVariablesNamedPropertyOrInverseKeepPassing() {
    // Compatibility (feature 087 second review, LOW-5 follow-up): the reservation scopes to path
    // variables only. A filter key always carries its datatype prefix and a query collection's own
    // query wins over the shipped list templates, so a filter or sort variable named 'property' or
    // 'inverse' collides with nothing and stays valid.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("prop", new FilterProperties("property", "iri", null)),
                Map.of("byInverse", new SortProperties("inverse", "desc", null)),
                "byInverse"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .isEmpty();
  }

  @Test
  void aListRequestNameOnAnEndpointThatBindsNoQueryVariablesKeepPassing() {
    // Scope (feature 087 second review, LOW-5 follow-up): only document and collection endpoints
    // bind path variables into queries, so the reservation does not reach the other kinds — a
    // static endpoint may keep a path variable named 'property'.
    EndpointProperties files = staticEndpoint("/files/{property}", "classpath:/files/");
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("files", files)))))
        .isEmpty();
  }

  @Test
  void twoFiltersSharingAVariableNameAreRefused() {
    // Correctness (feature 087 review, LOW-3): two filters declaring the same variable bind the
    // same SPARQL variable — one value would silently overwrite the other, and a client that
    // asked for two filters would get one. Mirrors the filter/sort sharing refusal.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of(
                    "year", new FilterProperties("year", "integer", null),
                    "otherYear", new FilterProperties("year", "integer", null)),
                Map.of(),
                null));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("variable 'year'") && v.contains("share a variable name"));
  }

  @Test
  void filterSortWithSearchEnabledOnAQueryCollectionPasses() {
    // Feature 098 (ADR 0126, decision 3): search-enabled is a plain boolean flag on the group —
    // the group gating of AC-5.1 is unchanged, so a query collection may enable search. Pin: the
    // pre-fix validator already accepted the group; the flag adds no new violation.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("year", new FilterProperties("year", "integer", null)),
                Map.of("date", new SortProperties("date", "desc", null)),
                "date",
                true));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .isEmpty();
  }

  @Test
  void aFilterSortGroupWithOnlySearchEnabledPasses() {
    // Feature 098 (ADR 0126): a group carrying only search-enabled is allowed — the endpoint
    // offers keyword search without filters or sorts. Pin of the updated isEmpty semantics.
    EndpointProperties collection = queryCollection(filterSort(Map.of(), Map.of(), null, true));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .isEmpty();
  }

  @Test
  void filterSortWithSearchEnabledOnADocumentEndpointIsRefused() {
    // Feature 098: the group gating is unchanged — search-enabled does not make the group valid
    // anywhere but on a query collection (AC-5.1). Pin: the pre-fix validator refused the group
    // here too.
    EndpointProperties document =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{id}",
            null,
            null,
            "{base}/id/{id}",
            null,
            null,
            null,
            null,
            null,
            filterSort(Map.of(), Map.of(), null, true),
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", document)))))
        .anyMatch(v -> v.contains("filter-sort") && v.contains("AC-5.1"));
  }

  @Test
  void aFilterAndSortWithHumanReadableLabelsPass() {
    // Feature 098 (ADR 0126, Q2 settled): an optional single-string label on a filter or sort is
    // configuration for the HTML form, not a validator concern — it violates no rule. Pin.
    EndpointProperties collection =
        queryCollection(
            filterSort(
                Map.of("year", new FilterProperties("year", "integer", "Jaar")),
                Map.of("date", new SortProperties("date", "desc", "Datum")),
                "date"));
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .isEmpty();
  }

  @Test
  void collectionResourceTemplateWithAnUndeclaredVariableIsRefused() {
    EndpointProperties collection =
        new EndpointProperties(
            Kind.COLLECTION,
            "/collection/{concept}/{id}",
            null,
            null,
            "{base}/id/{concept}/{other}",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("c", collection)))))
        .anyMatch(v -> v.contains("uses variable {other}"));
  }

  @Test
  void severalProfilesRequireDefaultProfile() {
    EndpointProperties doc =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{id}",
            null,
            null,
            "{base}/id/{id}",
            null,
            null,
            Map.of(
                "summary",
                    new ProfileProperties(
                        List.of("CONSTRUCT { ?resource ?p ?o } WHERE { ?resource ?p ?o }")),
                "full",
                    new ProfileProperties(
                        List.of("CONSTRUCT { ?s ?p ?resource } WHERE { ?s ?p ?resource }"))),
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", doc)))))
        .anyMatch(v -> v.contains("default-profile") && v.contains("AC-5.11"));
  }

  @Test
  void defaultProfileMustBeOneOfTheProfiles() {
    EndpointProperties doc =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{id}",
            null,
            null,
            "{base}/id/{id}",
            null,
            "other",
            Map.of(
                "summary", new ProfileProperties(List.of()),
                "full", new ProfileProperties(List.of())),
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", doc)))))
        .anyMatch(v -> v.contains("default-profile 'other'") && v.contains("AC-5.11"));
  }

  @Test
  void oneProfileIsTheDefaultWithoutNamingIt() {
    EndpointProperties doc =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{id}",
            null,
            null,
            "{base}/id/{id}",
            null,
            null,
            Map.of("full", new ProfileProperties(List.of())),
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", doc))))).isEmpty();
  }

  @Test
  void overlappingEndpointsWithEqualPrecedenceAreRefused() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "a", document("/x/{a}/c", "{base}/x/{a}/c"),
                    "b", document("/x/b/{z}", "{base}/x/b/{z}"))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(
            v ->
                (v.contains("'a'")
                    && v.contains("'b'")
                    && v.contains("equal precedence")
                    && v.contains("AC-5.6")));
  }

  @Test
  void moreSpecificTemplateThanAnotherIsAccepted() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "generic", document("/doc/{concept}/{id}", "{base}/id/{concept}/{id}"),
                    "specific", document("/doc/emissie/{id}", "{base}/id/emissie/{id}"))));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  @Test
  void redirectRequiresLocation() {
    EndpointProperties redirect =
        new EndpointProperties(
            Kind.REDIRECT,
            "/id/{id}",
            null,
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
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("id", redirect)))))
        .anyMatch(v -> v.contains("requires a location template"));
  }

  @Test
  void documentRequiresResourceTemplate() {
    EndpointProperties doc =
        new EndpointProperties(
            Kind.DOCUMENT,
            "/doc/{id}",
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
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", doc)))))
        .anyMatch(v -> v.contains("requires a resource URI template"));
  }

  @Test
  void templateVariableNotDeclaredInPathIsRefused() {
    EndpointProperties doc = document("/doc/{id}", "{base}/id/{id}/{extra}");
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of("doc", doc)))))
        .anyMatch(v -> v.contains("{extra}") && v.contains("does not declare"));
  }

  @Test
  void missingTenantIsRefused() {
    SpiegelProperties props =
        new SpiegelProperties(Map.of("store", SPARQL_STORE), Map.of(), List.of(), null, null);
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("at least one tenant"));
  }

  @Test
  void timeoutDefaultsToTenSeconds() {
    assertThat(SPARQL_STORE.timeout()).isEqualTo(Duration.ofSeconds(10));
  }

  @Test
  void jsonLdContextWithoutLeadingSlashIsRefused() {
    SpiegelProperties props = properties(tenant(Map.of(), "context/v1.jsonld"));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(
            v ->
                v.contains("tenant 'example'")
                    && v.contains("json-ld-context")
                    && v.contains("must start with '/'"));
  }

  @Test
  void jsonLdContextWithLeadingSlashIsAccepted() {
    SpiegelProperties props = properties(tenant(Map.of(), "/context/v1.jsonld"));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  @Test
  void staticEndpointWithLocationDirectoryIsAccepted() {
    EndpointProperties context = staticEndpoint("/context/{*file}", "classpath:/context/");
    SpiegelProperties props = properties(tenant(Map.of("context", context)));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  @Test
  void staticEndpointRequiresLocationDirectory() {
    SpiegelProperties props =
        properties(tenant(Map.of("context", staticEndpoint("/context/{*file}", null))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(
            v ->
                v.contains("endpoint 'context'")
                    && v.contains("a static endpoint requires a location directory"));
  }

  @Test
  void constructorThrowsNamingAllViolations() {
    SpiegelProperties props = new SpiegelProperties(null, Map.of(), List.of(), null, null);
    assertThatThrownBy(() -> new ConfigurationValidator(props))
        .isInstanceOf(InvalidConfigurationException.class)
        .hasMessageContaining("at least one tenant");
  }

  @Test
  void pageSizeOfOneAndOfTheMaximumIsAccepted() {
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of(), null, null, 1))))
        .isEmpty();
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of(), null, null, 1000))))
        .isEmpty();
  }

  @Test
  void pageSizeWhenAbsentIsAccepted() {
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of(), null, null, null))))
        .isEmpty();
  }

  @Test
  void pageSizeBelowOneIsRefused() {
    SpiegelProperties props = properties(tenant(Map.of(), null, null, 0));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(
            v ->
                v.contains("tenant 'example'")
                    && v.contains("page-size")
                    && v.contains("between 1 and 1000"));
  }

  @Test
  void pageSizeAboveTheMaximumIsRefused() {
    SpiegelProperties props = properties(tenant(Map.of(), null, null, 1001));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(
            v ->
                v.contains("tenant 'example'")
                    && v.contains("page-size")
                    && v.contains("between 1 and 1000")
                    && v.contains("1001"));
  }

  @Test
  void largePropertiesWithPrefixedNamesAreAccepted() {
    SpiegelProperties props =
        properties(tenant(Map.of(), null, List.of("skos:narrower", "dcat:dataset"), null));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  @Test
  void largePropertiesWhenAbsentAreAccepted() {
    assertThat(ConfigurationValidator.validate(properties(tenant(Map.of(), null, null, null))))
        .isEmpty();
  }

  @Test
  void largePropertyWithoutColonIsRefused() {
    SpiegelProperties props = properties(tenant(Map.of(), null, List.of("narrower"), null));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(
            v ->
                v.contains("tenant 'example'")
                    && v.contains("large-properties entry 'narrower'")
                    && v.contains("prefixed name"));
  }

  @Test
  void largePropertiesDefaultToEmpty() {
    assertThat(tenant(Map.of()).largeProperties()).isEmpty();
    assertThat(tenant(Map.of()).pageSize()).isNull();
  }

  @Test
  void inversePropertiesWithPrefixedNamesAreAccepted() {
    SpiegelProperties props =
        properties(tenant(Map.of(), null, null, List.of("skos:broader", "imjv:stof"), null));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  @Test
  void inversePropertyWithoutColonIsRefused() {
    SpiegelProperties props = properties(tenant(Map.of(), null, null, List.of("broader"), null));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(
            v ->
                v.contains("tenant 'example'")
                    && v.contains("inverse-properties entry 'broader'")
                    && v.contains("prefixed name"));
  }

  @Test
  void inversePropertiesDefaultToEmpty() {
    assertThat(tenant(Map.of()).inverseProperties()).isEmpty();
  }

  @Test
  void imagePropertyWithoutColonIsRefused() {
    TenantProperties tenant =
        new TenantProperties(
            URI.create("https://data.example.org"),
            null,
            "store",
            Map.of(),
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
            null,
            null,
            null,
            null,
            null,
            List.of("depiction"),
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
            null,
            null,
            null,
            null,
            null);
    assertThat(ConfigurationValidator.validate(properties(tenant)))
        .anyMatch(
            v ->
                v.contains("tenant 'example'")
                    && v.contains("image-properties entry 'depiction'")
                    && v.contains("prefixed name")
                    && v.contains("FR-HTML-14"));
  }

  @Test
  void imagePropertiesAndHostsDefaultToEmpty() {
    assertThat(tenant(Map.of()).imageProperties()).isEmpty();
    assertThat(tenant(Map.of()).imageHosts()).isEmpty();
    assertThat(tenant(Map.of()).imageUrlTemplate()).isNull();
  }

  private static SpiegelProperties propertiesWithDataSource(DataSourceProperties dataSource) {
    return new SpiegelProperties(
        Map.of("store", dataSource), Map.of("example", tenant(Map.of())), List.of(), null, null);
  }

  private static DataSourceProperties csvStore(DataSourceProperties.CsvMapping mapping) {
    return new DataSourceProperties(
        "csv",
        URI.create("classpath:/store.csv"),
        null,
        null,
        null,
        mapping,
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

  private static DataSourceProperties jsonStore(DataSourceProperties.JsonMapping mapping) {
    return new DataSourceProperties(
        "json",
        URI.create("classpath:/store.json"),
        null,
        null,
        null,
        null,
        mapping,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void csvDataSourceWithAValidMappingIsAccepted() {
    DataSourceProperties.CsvMapping mapping =
        new DataSourceProperties.CsvMapping(
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false),
                new DataSourceProperties.ColumnMapping(
                    "name", "http://www.w3.org/2000/01/rdf-schema#label", null, "nl", false),
                new DataSourceProperties.ColumnMapping(
                    "population",
                    "https://example.org/ns/population",
                    "http://www.w3.org/2001/XMLSchema#integer",
                    null,
                    false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(csvStore(mapping))))
        .isEmpty();
  }

  @Test
  void csvDataSourceWithoutMappingIsRefused() {
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(csvStore(null))))
        .anyMatch(v -> v.contains("kind csv requires a mapping"));
  }

  @Test
  void csvMappingWithoutColumnsIsRefused() {
    DataSourceProperties.CsvMapping mapping =
        new DataSourceProperties.CsvMapping("https://example.org/id/{code}", List.of());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(csvStore(mapping))))
        .anyMatch(v -> v.contains("no column mappings"));
  }

  @Test
  void csvColumnWithoutPredicateIsRefused() {
    DataSourceProperties.CsvMapping mapping =
        new DataSourceProperties.CsvMapping(
            "https://example.org/id/{code}",
            List.of(new DataSourceProperties.ColumnMapping("code", null, null, null, false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(csvStore(mapping))))
        .anyMatch(v -> v.contains("has no predicate"));
  }

  @Test
  void csvColumnWithBothDatatypeAndLanguageIsRefused() {
    DataSourceProperties.CsvMapping mapping =
        new DataSourceProperties.CsvMapping(
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code",
                    "https://example.org/ns/code",
                    "http://www.w3.org/2001/XMLSchema#integer",
                    "nl",
                    false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(csvStore(mapping))))
        .anyMatch(v -> v.contains("both datatype and language"));
  }

  @Test
  void jsonDataSourceWithAValidMappingIsAccepted() {
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            "/items",
            "https://example.org/id/{/code}",
            List.of(
                new DataSourceProperties.PointerMapping(
                    "/code", "https://example.org/ns/code", null, null, false),
                new DataSourceProperties.PointerMapping(
                    "/name", "http://www.w3.org/2000/01/rdf-schema#label", null, "nl", false),
                new DataSourceProperties.PointerMapping(
                    "/population",
                    "https://example.org/ns/population",
                    "http://www.w3.org/2001/XMLSchema#integer",
                    null,
                    false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(jsonStore(mapping))))
        .isEmpty();
  }

  @Test
  void jsonDataSourceWithoutMappingIsRefused() {
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(jsonStore(null))))
        .anyMatch(v -> v.contains("kind json requires a json-mapping"));
  }

  @Test
  void jsonMappingWithoutRowsPointerIsRefused() {
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            null,
            "https://example.org/id/{/code}",
            List.of(
                new DataSourceProperties.PointerMapping(
                    "/code", "https://example.org/ns/code", null, null, false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(jsonStore(mapping))))
        .anyMatch(v -> v.contains("no rows-pointer"));
  }

  @Test
  void jsonMappingWithoutSubjectTemplateIsRefused() {
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            "/items",
            null,
            List.of(
                new DataSourceProperties.PointerMapping(
                    "/code", "https://example.org/ns/code", null, null, false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(jsonStore(mapping))))
        .anyMatch(v -> v.contains("no subject-template"));
  }

  @Test
  void jsonMappingWithoutPointerMappingsIsRefused() {
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping("/items", "https://example.org/id/{/code}", List.of());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(jsonStore(mapping))))
        .anyMatch(v -> v.contains("no pointer mappings"));
  }

  @Test
  void jsonPointerWithoutPredicateIsRefused() {
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            "/items",
            "https://example.org/id/{/code}",
            List.of(new DataSourceProperties.PointerMapping("/code", null, null, null, false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(jsonStore(mapping))))
        .anyMatch(v -> v.contains("has no predicate"));
  }

  @Test
  void jsonPointerWithBothDatatypeAndLanguageIsRefused() {
    DataSourceProperties.JsonMapping mapping =
        new DataSourceProperties.JsonMapping(
            "/items",
            "https://example.org/id/{/code}",
            List.of(
                new DataSourceProperties.PointerMapping(
                    "/code",
                    "https://example.org/ns/code",
                    "http://www.w3.org/2001/XMLSchema#integer",
                    "nl",
                    false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(jsonStore(mapping))))
        .anyMatch(v -> v.contains("both datatype and language"));
  }

  private static DataSourceProperties postgresqlStore(
      DataSourceProperties.PostgresqlMapping mapping) {
    return new DataSourceProperties(
        "postgresql",
        URI.create("jdbc:postgresql://db.example.org:5432/mydb"),
        null,
        null,
        null,
        null,
        null,
        mapping,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  private static DataSourceProperties.PostgresqlMapping postgresqlMapping() {
    return new DataSourceProperties.PostgresqlMapping(
        "countries",
        "https://example.org/id/{code}",
        List.of(
            new DataSourceProperties.ColumnMapping(
                "code", "https://example.org/ns/code", null, null, false),
            new DataSourceProperties.ColumnMapping(
                "name", "http://www.w3.org/2000/01/rdf-schema#label", null, "nl", false)));
  }

  @Test
  void postgresqlDataSourceWithAValidMappingIsAccepted() {
    assertThat(
            ConfigurationValidator.validate(
                propertiesWithDataSource(postgresqlStore(postgresqlMapping()))))
        .isEmpty();
  }

  @Test
  void postgresqlDataSourceWithoutMappingIsRefused() {
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(postgresqlStore(null))))
        .anyMatch(v -> v.contains("kind postgresql requires a postgresql-mapping"));
  }

  @Test
  void postgresqlMappingWithoutTableIsRefused() {
    DataSourceProperties.PostgresqlMapping mapping =
        new DataSourceProperties.PostgresqlMapping(
            null, "https://example.org/id/{code}", postgresqlMapping().columns());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(postgresqlStore(mapping))))
        .anyMatch(v -> v.contains("the postgresql mapping has no table"));
  }

  @Test
  void postgresqlMappingWithoutSubjectTemplateIsRefused() {
    DataSourceProperties.PostgresqlMapping mapping =
        new DataSourceProperties.PostgresqlMapping(
            "countries", null, postgresqlMapping().columns());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(postgresqlStore(mapping))))
        .anyMatch(v -> v.contains("the postgresql mapping has no subject-template"));
  }

  @Test
  void postgresqlMappingWithoutColumnsIsRefused() {
    DataSourceProperties.PostgresqlMapping mapping =
        new DataSourceProperties.PostgresqlMapping(
            "countries", "https://example.org/id/{code}", List.of());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(postgresqlStore(mapping))))
        .anyMatch(v -> v.contains("the postgresql mapping has no column mappings"));
  }

  @Test
  void postgresqlColumnWithoutPredicateIsRefused() {
    DataSourceProperties.PostgresqlMapping mapping =
        new DataSourceProperties.PostgresqlMapping(
            "countries",
            "https://example.org/id/{code}",
            List.of(new DataSourceProperties.ColumnMapping("code", null, null, null, false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(postgresqlStore(mapping))))
        .anyMatch(v -> v.contains("has no predicate"));
  }

  @Test
  void postgresqlColumnWithBothDatatypeAndLanguageIsRefused() {
    DataSourceProperties.PostgresqlMapping mapping =
        new DataSourceProperties.PostgresqlMapping(
            "countries",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code",
                    "https://example.org/ns/code",
                    "http://www.w3.org/2001/XMLSchema#integer",
                    "nl",
                    false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(postgresqlStore(mapping))))
        .anyMatch(v -> v.contains("both datatype and language"));
  }

  private static DataSourceProperties trinoStore(DataSourceProperties.TrinoMapping mapping) {
    return new DataSourceProperties(
        "trino",
        URI.create("jdbc:trino://trino.example.org:8080/mycatalog"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        mapping,
        null,
        null,
        null,
        null,
        null);
  }

  private static DataSourceProperties.TrinoMapping trinoMapping() {
    return new DataSourceProperties.TrinoMapping(
        "mycatalog.myschema.countries",
        "https://example.org/id/{code}",
        List.of(
            new DataSourceProperties.ColumnMapping(
                "code", "https://example.org/ns/code", null, null, false),
            new DataSourceProperties.ColumnMapping(
                "name", "http://www.w3.org/2000/01/rdf-schema#label", null, "nl", false)));
  }

  @Test
  void trinoDataSourceWithAValidMappingIsAccepted() {
    assertThat(
            ConfigurationValidator.validate(propertiesWithDataSource(trinoStore(trinoMapping()))))
        .isEmpty();
  }

  @Test
  void trinoDataSourceWithoutMappingIsRefused() {
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(trinoStore(null))))
        .anyMatch(v -> v.contains("kind trino requires a trino-mapping"));
  }

  @Test
  void trinoMappingWithoutTableIsRefused() {
    DataSourceProperties.TrinoMapping mapping =
        new DataSourceProperties.TrinoMapping(
            null, "https://example.org/id/{code}", trinoMapping().columns());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(trinoStore(mapping))))
        .anyMatch(v -> v.contains("the trino mapping has no table"));
  }

  @Test
  void trinoMappingWithoutSubjectTemplateIsRefused() {
    DataSourceProperties.TrinoMapping mapping =
        new DataSourceProperties.TrinoMapping(
            "mycatalog.myschema.countries", null, trinoMapping().columns());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(trinoStore(mapping))))
        .anyMatch(v -> v.contains("the trino mapping has no subject-template"));
  }

  @Test
  void trinoMappingWithoutColumnsIsRefused() {
    DataSourceProperties.TrinoMapping mapping =
        new DataSourceProperties.TrinoMapping(
            "mycatalog.myschema.countries", "https://example.org/id/{code}", List.of());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(trinoStore(mapping))))
        .anyMatch(v -> v.contains("the trino mapping has no column mappings"));
  }

  @Test
  void trinoColumnWithoutPredicateIsRefused() {
    DataSourceProperties.TrinoMapping mapping =
        new DataSourceProperties.TrinoMapping(
            "mycatalog.myschema.countries",
            "https://example.org/id/{code}",
            List.of(new DataSourceProperties.ColumnMapping("code", null, null, null, false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(trinoStore(mapping))))
        .anyMatch(v -> v.contains("has no predicate"));
  }

  @Test
  void trinoColumnWithBothDatatypeAndLanguageIsRefused() {
    DataSourceProperties.TrinoMapping mapping =
        new DataSourceProperties.TrinoMapping(
            "mycatalog.myschema.countries",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code",
                    "https://example.org/ns/code",
                    "http://www.w3.org/2001/XMLSchema#integer",
                    "nl",
                    false)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(trinoStore(mapping))))
        .anyMatch(v -> v.contains("both datatype and language"));
  }

  private static DataSourceProperties xmlStore(DataSourceProperties.XmlMapping mapping) {
    return new DataSourceProperties(
        "xml",
        URI.create("classpath:/store.xml"),
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        mapping,
        null,
        null,
        null,
        null);
  }

  private static DataSourceProperties.XmlMapping xmlMapping() {
    return new DataSourceProperties.XmlMapping(
        "/countries/country",
        "https://example.org/id/{code}",
        List.of(
            new DataSourceProperties.XPathMapping(
                "code", "https://example.org/ns/code", null, null),
            new DataSourceProperties.XPathMapping(
                "name", "http://www.w3.org/2000/01/rdf-schema#label", null, "nl")));
  }

  @Test
  void xmlDataSourceWithAValidMappingIsAccepted() {
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(xmlMapping()))))
        .isEmpty();
  }

  @Test
  void xmlDataSourceWithoutMappingIsRefused() {
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(null))))
        .anyMatch(v -> v.contains("kind xml requires an xml-mapping"));
  }

  @Test
  void xmlMappingWithoutRowsXPathIsRefused() {
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            null, "https://example.org/id/{code}", xmlMapping().mappings());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(mapping))))
        .anyMatch(v -> v.contains("the xml-mapping has no rows-xpath"));
  }

  @Test
  void xmlMappingWithoutSubjectTemplateIsRefused() {
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping("/countries/country", null, xmlMapping().mappings());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(mapping))))
        .anyMatch(v -> v.contains("the xml-mapping has no subject-template"));
  }

  @Test
  void xmlMappingWithoutXPathMappingsIsRefused() {
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country", "https://example.org/id/{code}", List.of());
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(mapping))))
        .anyMatch(v -> v.contains("the xml-mapping has no XPath mappings"));
  }

  @Test
  void xmlXPathWithoutPredicateIsRefused() {
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country",
            "https://example.org/id/{code}",
            List.of(new DataSourceProperties.XPathMapping("code", null, null, null)));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(mapping))))
        .anyMatch(v -> v.contains("has no predicate"));
  }

  @Test
  void xmlXPathWithBothDatatypeAndLanguageIsRefused() {
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.XPathMapping(
                    "code",
                    "https://example.org/ns/code",
                    "http://www.w3.org/2001/XMLSchema#integer",
                    "nl")));
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(mapping))))
        .anyMatch(v -> v.contains("both datatype and language"));
  }

  @Test
  void xmlMappingWithANegativeMaxInMemoryRowsIsRefused() {
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country", "https://example.org/id/{code}", xmlMapping().mappings(), -1);
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(mapping))))
        .anyMatch(v -> v.contains("negative max-in-memory-rows"));
  }

  @Test
  void xmlMappingWithAnIriMappingAndAMaxInMemoryRowsIsAccepted() {
    DataSourceProperties.XmlMapping mapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.XPathMapping(
                    "same-as", "http://www.w3.org/2002/07/owl#sameAs", null, null, true)),
            1000);
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(xmlStore(mapping))))
        .isEmpty();
  }

  @Test
  void anUnsupportedKindNamesXmlAmongTheSupportedKinds() {
    DataSourceProperties store =
        new DataSourceProperties(
            "yaml",
            URI.create("classpath:/store.yaml"),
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
    assertThat(ConfigurationValidator.validate(propertiesWithDataSource(store)))
        .anyMatch(v -> v.contains("unsupported kind 'yaml'") && v.contains("'xml'"));
  }

  private static TenantProperties tenantWithLicences(
      Map<String, EndpointProperties> endpoints, Map<String, URI> licencePerLevel) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        "store",
        endpoints,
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
        licencePerLevel);
  }

  @Test
  void licencePerLevelWithAnUnknownLevelIsRefused() {
    SpiegelProperties props =
        properties(
            tenantWithLicences(
                Map.of("doc", document("/doc/{id}", "{base}/id/{id}")),
                Map.of("WRONG", URI.create("https://example.org/terms"))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("licence-per-level") && v.contains("WRONG"));
  }

  @Test
  void licencePerLevelWithValidLevelsPasses() {
    SpiegelProperties props =
        properties(
            tenantWithLicences(
                Map.of("doc", document("/doc/{id}", "{base}/id/{id}")),
                Map.of(
                    "INTERNAL", URI.create("https://example.org/internal"),
                    "PUBLIC", URI.create("https://example.org/public"))));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  private static EndpointProperties documentWithResolver(
      String path, String resource, String resolver, java.util.List<String> accept) {
    return new EndpointProperties(
        Kind.DOCUMENT,
        path,
        null,
        null,
        resource,
        null,
        null,
        null,
        null,
        null,
        null,
        resolver,
        accept);
  }

  private static EndpointProperties redirectWithResolver(
      String path, String location, String resolver, java.util.List<String> accept) {
    return new EndpointProperties(
        Kind.REDIRECT,
        path,
        location,
        303,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        resolver,
        accept);
  }

  @Test
  void anUnknownResolverIsRefused() {
    SpiegelProperties props =
        properties(tenant(Map.of("doc", documentWithResolver("/describe", null, "magic", null))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("unknown resolver") && v.contains("magic"));
  }

  @Test
  void uriParameterRequiresAnAllowlist() {
    SpiegelProperties props =
        properties(
            tenant(Map.of("doc", documentWithResolver("/describe", null, "uri-parameter", null))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("non-empty accept allowlist"));
  }

  @Test
  void uriParameterRequiresAFixedPath() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "doc",
                    documentWithResolver(
                        "/doc/{id}",
                        null,
                        "uri-parameter",
                        List.of("https://data.example.org/")))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("fixed path without variables"));
  }

  @Test
  void uriParameterNeedsNoResourceTemplate() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "doc",
                    documentWithResolver(
                        "/describe",
                        null,
                        "uri-parameter",
                        List.of("https://data.example.org/id/")))));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  @Test
  void acceptOnAPathTemplateEndpointIsRefused() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "doc",
                    documentWithResolver(
                        "/doc/{id}",
                        "{base}/id/{id}",
                        null,
                        List.of("https://data.example.org/")))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("accept requires resolver uri-parameter"));
  }

  @Test
  void aResolverOnARedirectEndpointIsRefused() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "id",
                    redirectWithResolver(
                        "/id/{id}",
                        "/doc/{id}",
                        "uri-parameter",
                        List.of("https://data.example.org/")))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("only valid on document and collection endpoints"));
  }

  @Test
  void dataLookupIsRefusedUntilPhase2() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of("doc", documentWithResolver("/doc/obj/{code}", null, "data-lookup", null))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(v -> v.contains("data-lookup is not implemented yet"));
  }

  @Test
  void aMalformedAcceptPrefixIsRefused() {
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "doc",
                    documentWithResolver(
                        "/describe", null, "uri-parameter", List.of("not a uri")))));
    assertThat(ConfigurationValidator.validate(props)).anyMatch(v -> v.contains("accept prefix"));
  }

  @Test
  void aUriParameterPathCollidingWithAnotherEndpointOfEqualPrecedenceIsRefused() {
    // AC-7.3 (FR-EP-03): the start-up overlap check refuses a fixed resolver path that collides
    // with an existing template of equal precedence, naming both endpoints. A uri-parameter
    // endpoint has a fixed path without variables, so equal precedence means another endpoint on
    // the same fixed path — a fixed path is strictly more specific than any variable template
    // (the acceptance pin below guards that scope).
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "describe",
                    documentWithResolver(
                        "/describe",
                        null,
                        "uri-parameter",
                        List.of("https://data.example.org/id/")),
                    "echo",
                    document("/describe", "{base}/id/echo"))));
    assertThat(ConfigurationValidator.validate(props))
        .anyMatch(
            v ->
                v.contains("'describe'") && v.contains("'echo'") && v.contains("equal precedence"));
  }

  @Test
  void aUriParameterPathMoreSpecificThanAnExistingTemplateIsAccepted() {
    // AC-7.3 scope pin: the overlap refusal reaches equal precedence only — a fixed resolver path
    // under an existing variable template is more specific, routes deterministically and stays
    // valid, exactly like a more specific path-template endpoint.
    SpiegelProperties props =
        properties(
            tenant(
                Map.of(
                    "doc",
                    document("/doc/{concept}/{id}", "{base}/id/{concept}/{id}"),
                    "describe",
                    documentWithResolver(
                        "/doc/organisatie/42",
                        null,
                        "uri-parameter",
                        List.of("https://data.example.org/id/")))));
    assertThat(ConfigurationValidator.validate(props)).isEmpty();
  }

  /** A data source with the given graph-permissions declaration and level credential keys. */
  private static DataSourceProperties storeWithGraphPermissions(
      Boolean graphPermissions, Map<String, String> levelCredentialKeys) {
    return new DataSourceProperties(
        "sparql",
        URI.create("https://example.org/sparql"),
        null,
        null,
        levelCredentialKeys,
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
        graphPermissions);
  }

  private static List<String> validateStore(DataSourceProperties store) {
    return ConfigurationValidator.validate(
        new SpiegelProperties(
            Map.of("store", store), Map.of("example", tenant(Map.of())), List.of(), null, null));
  }

  @Test
  void graphPermissionsFalseWithSeveralLevelKeysIsRefused() {
    // ADR 0011, decisions 6-7 (tech-ontop follow-up, Option A): a source that declares it does
    // not enforce graph permissions and is explicitly configured for several access levels on one
    // URL is refused at start-up, naming the source.
    List<String> violations =
        validateStore(
            storeWithGraphPermissions(false, Map.of("PUBLIC", "pub-key", "INTERNAL", "int-key")));

    assertThat(violations)
        .anyMatch(
            v ->
                v.contains("data source 'store'")
                    && v.contains("graph-permissions is false")
                    && v.contains("ADR 0011"));
  }

  @Test
  void graphPermissionsFalseWithOneLevelKeyIsAccepted() {
    // PIN: a source without graph permissions serving exactly one explicitly mapped level is the
    // permitted single-level case (ADR 0011, decision 7).
    assertThat(validateStore(storeWithGraphPermissions(false, Map.of("PUBLIC", "pub-key"))))
        .isEmpty();
  }

  @Test
  void graphPermissionsFalseWithoutLevelKeysIsAccepted() {
    // PIN (deliberate readings, options A and B): no level keys means the conservative option-A
    // rule does not fire, and this tenant has a single level (PUBLIC), so the option-B
    // reachability rule counts one level and does not fire either. The multi-level
    // credential-fallback case is refused by validateGraphPermissionsReachability.
    assertThat(validateStore(storeWithGraphPermissions(false, Map.of()))).isEmpty();
  }

  @Test
  void graphPermissionsTrueWithSeveralLevelKeysIsAccepted() {
    // PIN: a store that enforces graph permissions may serve several levels on one URL.
    assertThat(
            validateStore(
                storeWithGraphPermissions(
                    true, Map.of("PUBLIC", "pub-key", "INTERNAL", "int-key"))))
        .isEmpty();
  }

  @Test
  void undeclaredGraphPermissionsWithSeveralLevelKeysIsAccepted() {
    // PIN (deliberate reading): undeclared keeps today's behaviour; the rule applies only to an
    // explicit false.
    assertThat(
            validateStore(
                storeWithGraphPermissions(
                    null, Map.of("PUBLIC", "pub-key", "INTERNAL", "int-key"))))
        .isEmpty();
  }

  // --- Per-level data-source routing (ADR 0116, work item B, option 2) ---

  private static EndpointProperties endpointWithLevels(
      Kind kind, String path, String dataSource, Map<String, String> dataSourcesPerLevel) {
    return new EndpointProperties(
        kind,
        path,
        null,
        null,
        "{base}/id/{concept}/{id}",
        dataSource,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        dataSourcesPerLevel);
  }

  /** A tenant with a role-to-level mapping and an optional default data source. */
  private static TenantProperties tenantWithLevels(
      Map<String, EndpointProperties> endpoints,
      String defaultDataSource,
      Map<String, String> accessLevels) {
    return tenantWithLevels(endpoints, defaultDataSource, accessLevels, null);
  }

  /**
   * A tenant with a role-to-level mapping, an optional default data source and optional search
   * settings (FR-SRCH-02, feature 054).
   */
  private static TenantProperties tenantWithLevels(
      Map<String, EndpointProperties> endpoints,
      String defaultDataSource,
      Map<String, String> accessLevels,
      TenantProperties.SearchSettingsProperties searchSettings) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        defaultDataSource,
        endpoints,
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
        accessLevels,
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
        null,
        null,
        null,
        null,
        null,
        null,
        searchSettings,
        null,
        null,
        null,
        null,
        null);
  }

  private static List<String> validateTenant(TenantProperties tenant) {
    return ConfigurationValidator.validate(
        new SpiegelProperties(
            Map.of("store", SPARQL_STORE), Map.of("example", tenant), List.of(), null, null));
  }

  @Test
  void perLevelRoutingWithAnUnknownLevelNameIsRefused() {
    TenantProperties tenant =
        tenantWithLevels(
            Map.of(
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT, "/doc/{concept}/{id}", null, Map.of("superuser", "store"))),
            "store",
            null);

    assertThat(validateTenant(tenant))
        .anyMatch(
            v -> v.contains("data-sources-per-level level 'superuser' is not an access level"));
  }

  @Test
  void perLevelRoutingWithAnUnconfiguredSourceIsRefused() {
    TenantProperties tenant =
        tenantWithLevels(
            Map.of(
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT, "/doc/{concept}/{id}", null, Map.of("INTERNAL", "missing"))),
            "store",
            null);

    assertThat(validateTenant(tenant))
        .anyMatch(
            v ->
                v.contains(
                    "data source 'missing' of level 'INTERNAL' is not a configured data source"));
  }

  @Test
  void perLevelRoutingOnANonRoutingKindIsRefused() {
    TenantProperties tenant =
        tenantWithLevels(
            Map.of(
                "redirect",
                endpointWithLevels(
                    Kind.REDIRECT, "/old/{concept}/{id}", null, Map.of("INTERNAL", "store"))),
            "store",
            null);

    assertThat(validateTenant(tenant))
        .anyMatch(
            v ->
                v.contains(
                    "data-sources-per-level is only allowed on a document or collection endpoint"));
  }

  @Test
  void perLevelRoutingNamingALevelTwiceAfterNormalizationIsRefused() {
    TenantProperties tenant =
        tenantWithLevels(
            Map.of(
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT,
                    "/doc/{concept}/{id}",
                    null,
                    Map.of("internal", "store", "INTERNAL", "store"))),
            "store",
            null);

    assertThat(validateTenant(tenant))
        .anyMatch(v -> v.contains("data-sources-per-level names level 'INTERNAL' twice"));
  }

  @Test
  void perLevelRoutingMustResolveEveryLevelOfTheTenant() {
    // No default data source and no endpoint data source: only the mapped level resolves, so the
    // anonymous PUBLIC level does not (next to the ADR 0029 rule that refuses the missing default).
    TenantProperties tenant =
        tenantWithLevels(
            Map.of(
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT, "/doc/{concept}/{id}", null, Map.of("INTERNAL", "store"))),
            null,
            Map.of("employee", "INTERNAL"));

    assertThat(validateTenant(tenant))
        .anyMatch(v -> v.contains("resolves no data source for access level 'PUBLIC'"));
  }

  @Test
  void perLevelRoutingWithADefaultAndConfiguredSourcesIsAccepted() {
    TenantProperties tenant =
        tenantWithLevels(
            Map.of(
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT, "/doc/{concept}/{id}", null, Map.of("INTERNAL", "store"))),
            "store",
            Map.of("employee", "INTERNAL"));

    assertThat(validateTenant(tenant))
        .noneMatch(
            v -> v.contains("data-sources-per-level") || v.contains("resolves no data source"));
  }

  // --- The full single-level rule (ADR 0011, decisions 6-7; work item A, option B) ---

  @Test
  void graphPermissionsFalseReachedByTwoLevelsViaDefaultEndpointsIsRefused() {
    // A multi-level tenant without explicit endpoints: the default document and sparql endpoints
    // reach the default source for every level, so a source without graph permissions is shared
    // by PUBLIC and INTERNAL and is refused.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of())),
            Map.of("example", tenantWithLevels(Map.of(), "store", Map.of("employee", "INTERNAL"))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'store'")
                    && v.contains("graph-permissions is false but 2 access levels reach it"));
  }

  @Test
  void graphPermissionsFalseReachedByTwoLevelsViaPerLevelRoutingIsRefused() {
    // Both levels resolve to the same source through data-sources-per-level: refused.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithLevels(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            null,
                            Map.of("PUBLIC", "store", "INTERNAL", "store"))),
                    "store",
                    Map.of("employee", "INTERNAL"))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(v -> v.contains("graph-permissions is false but 2 access levels reach it"));
  }

  @Test
  void graphPermissionsFalseReachedByOneLevelViaPerLevelRoutingIsAccepted() {
    // Each level resolves to its own source; the source without graph permissions serves PUBLIC
    // only, which is the permitted single-level case.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithLevels(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            null,
                            Map.of("PUBLIC", "store", "INTERNAL", "other"))),
                    "other",
                    Map.of("employee", "INTERNAL"))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .noneMatch(v -> v.contains("access levels reach it"));
  }

  @Test
  void graphPermissionsFalseReachedViaSparqlEndpointByAllLevelsIsRefused() {
    // A sparql endpoint is queried by every level of the tenant on one URL with credential
    // fallback, so all levels reach its source even when the document endpoints route per level.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithLevels(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            null,
                            Map.of("PUBLIC", "store", "INTERNAL", "other")),
                        "sparql",
                        endpointWithLevels(Kind.SPARQL, "/sparql", "store", Map.of())),
                    "other",
                    Map.of("employee", "INTERNAL"))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(v -> v.contains("graph-permissions is false but 2 access levels reach it"));
  }

  @Test
  void graphPermissionsUndeclaredReachedBySeveralLevelsIsAccepted() {
    // PIN: the rule fires only on an explicit graph-permissions: false; undeclared keeps today's
    // behaviour even when several levels reach the source.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", SPARQL_STORE),
            Map.of("example", tenantWithLevels(Map.of(), "store", Map.of("employee", "INTERNAL"))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .noneMatch(v -> v.contains("access levels reach it"));
  }

  // --- Cross-source search fan-out (FR-SRCH-02, feature 054, ADR 0082) ---

  /** A csv data source with a minimal valid mapping and an explicit graph-permissions: false. */
  private static DataSourceProperties csvStoreWithGraphPermissionsFalse() {
    return new DataSourceProperties(
        "csv",
        URI.create("classpath:/data.csv"),
        null,
        null,
        null,
        new DataSourceProperties.CsvMapping(
            "https://example.org/id/{id}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "id", "https://example.org/id", null, null, false))),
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
        false);
  }

  @Test
  void graphPermissionsFalseReachedByPublicOnlyViaCrossSourceSearchFanOutIsAccepted() {
    // Approval 2 (2026-12-25), RED-FIRST evidence for the previous false refusal: the search
    // fan-out counts PUBLIC only, matching the anonymous runtime (SearchEndpointHandler.runSearch),
    // so the additional source 'extra' named in search-settings.sources is reached by PUBLIC alone
    // even for this two-level tenant. The pre-approval validator counted every tenant level on the
    // fan-out and refused this fixture. The deferred default-source routes reach 'store'
    // (undeclared), not 'extra', and document routing keeps the levels on their own sources.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithLevels(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            null,
                            Map.of("PUBLIC", "store", "INTERNAL", "other")),
                        "search",
                        endpointWithLevels(Kind.SEARCH, "/search", "store", Map.of())),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    new TenantProperties.SearchSettingsProperties(
                        null, null, List.of("extra"), null))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void graphPermissionsFalseOnANonSparqlCrossSourceSearchSourceIsNotCounted() {
    // CONTROL (security review turn 1, item 1): two-level and kind-filter-sensitive — document
    // routing sends INTERNAL to the csv source 'extra' and search-settings.sources names it, so
    // the fixture is accepted only while the SPARQL kind filter keeps the fan-out from counting
    // 'extra'; removing the filter adds PUBLIC and refuses it.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", csvStoreWithGraphPermissionsFalse()),
            Map.of(
                "example",
                tenantWithLevels(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            null,
                            Map.of("PUBLIC", "other", "INTERNAL", "extra")),
                        "search",
                        endpointWithLevels(Kind.SEARCH, "/search", "store", Map.of())),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    new TenantProperties.SearchSettingsProperties(
                        null, null, List.of("extra"), null))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void graphPermissionsFalseReachedByOneLevelViaCrossSourceSearchFanOutIsAccepted() {
    // CONTROL: a single-level tenant (PUBLIC only, no role-to-level mapping) reaches the fan-out
    // source 'extra' through the search endpoint with exactly one level, which is the permitted
    // single-level case.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithLevels(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            null,
                            Map.of("PUBLIC", "store", "INTERNAL", "other")),
                        "search",
                        endpointWithLevels(Kind.SEARCH, "/search", "store", Map.of())),
                    "store",
                    null,
                    new TenantProperties.SearchSettingsProperties(
                        null, null, List.of("extra"), null))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .noneMatch(v -> v.contains("access levels reach it"));
  }

  // Approvals 1 and 2 (2026-12-25): the six deferred PUBLIC query paths join the reachability
  // calculation and the search routes count PUBLIC only, matching the anonymous runtime. The tests
  // marked RED-FIRST fail against the pre-approval validator (previous false approval or false
  // refusal); the controls pass before and after the change.

  /**
   * A tenant with the route-relevant knobs for the deferred PUBLIC query paths (approvals 1 and 2,
   * 2026-12-25). Blocks, sitemap queries, the event query and the portal query are left unset on
   * purpose: the runtime applies its shared defaults, so those routes are active whenever their
   * source resolves.
   */
  private static TenantProperties tenantWithRoutes(
      Map<String, EndpointProperties> endpoints,
      String defaultDataSource,
      Map<String, String> accessLevels,
      TenantProperties.SearchSettingsProperties searchSettings,
      String portalSource,
      TenantProperties.HierarchyProperties hierarchy) {
    return new TenantProperties(
        URI.create("https://data.example.org"),
        null,
        defaultDataSource,
        endpoints,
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
        accessLevels,
        null,
        null,
        null,
        null,
        portalSource,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        hierarchy,
        null,
        null,
        null,
        null,
        null,
        searchSettings,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void graphPermissionsFalseReachedByPublicOnlyViaSearchPrimaryIsAccepted() {
    // Approval 2, RED-FIRST evidence for the previous false refusal: the search primary source
    // counts PUBLIC only, matching the anonymous runtime, so this two-level tenant reaches 'store'
    // through the search endpoint at PUBLIC alone and through document routing only on 'other'.
    // The pre-approval validator counted every tenant level on the search endpoint and refused
    // the fixture.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "doc",
                        endpointWithLevels(Kind.DOCUMENT, "/doc/{concept}/{id}", "other", Map.of()),
                        "search",
                        endpointWithLevels(Kind.SEARCH, "/search", "store", Map.of())),
                    "other",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void graphPermissionsFalseReachedByPublicViaSearchAndInternalViaDocumentIsRefused() {
    // CONTROL (green before and after approval 2): the security property survives — PUBLIC via
    // the search primary source and INTERNAL via per-level document routing still share 'store'.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "store")),
                        "search",
                        endpointWithLevels(Kind.SEARCH, "/search", "store", Map.of())),
                    "other",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'store'")
                    && v.contains("graph-permissions is false but 2 access levels reach it")
                    && v.contains("[INTERNAL, PUBLIC]"));
  }

  @Test
  void graphPermissionsFalseReachedByPublicViaDefaultRoutesAndInternalViaDocumentIsRefused() {
    // Approval 1, RED-FIRST evidence for the previous false approval: the sitemap and the
    // void/dataset-description statistics run anonymously on the tenant default for every tenant,
    // so 'store' (the default) is reached by PUBLIC through those deferred routes and by INTERNAL
    // through document routing — two levels, refused. The pre-approval validator counted no
    // deferred route and approved the fixture with INTERNAL alone. The thesaurus hierarchy, the
    // portal catalogue and default-fallback page/events share this same default source.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "store"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'store'")
                    && v.contains("graph-permissions is false but 2 access levels reach it")
                    && v.contains("[INTERNAL, PUBLIC]"));
  }

  @Test
  void graphPermissionsFalseReachedByPublicViaPageOverrideAndInternalViaDocumentIsRefused() {
    // Approval 1, RED-FIRST evidence: a page endpoint with its own data source runs the front-page
    // blocks anonymously on that override source, so 'extra' is reached by PUBLIC through the
    // blocks and by INTERNAL through document routing — refused. The pre-approval validator
    // counted no page route and approved the fixture with INTERNAL alone.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "page",
                        endpointWithLevels(Kind.PAGE, "/", "extra", Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "extra"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'extra'")
                    && v.contains("graph-permissions is false but 2 access levels reach it"));
  }

  @Test
  void graphPermissionsFalseReachedByPublicViaEventsOverrideAndInternalViaDocumentIsRefused() {
    // Approval 1, RED-FIRST evidence: an events endpoint with its own data source runs the events
    // query anonymously on that override source — the same shape as the page-blocks test above.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "events",
                        endpointWithLevels(Kind.EVENTS, "/events", "extra", Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "extra"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'extra'")
                    && v.contains("graph-permissions is false but 2 access levels reach it"));
  }

  @Test
  void graphPermissionsFalseOnPageAndEventsDefaultFallbackIsAccepted() {
    // CONTROL (endpoint override versus default): page and events endpoints that name no data
    // source fall back to the tenant default ('store', without a graph-permissions declaration),
    // so 'extra' is reached by INTERNAL alone through document routing — accepted. A validator
    // that wrongly counted the override source 'extra' for these endpoints would refuse.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "page",
                        endpointWithLevels(Kind.PAGE, "/", null, Map.of()),
                        "events",
                        endpointWithLevels(Kind.EVENTS, "/events", null, Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "extra"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void graphPermissionsFalseWithNoPageEventsOrPortalEndpointIsAccepted() {
    // CONTROL (inactive routes): with no page, events or portal endpoint configured, those routes
    // run nothing; 'extra' is reached by INTERNAL alone through document routing — accepted, with
    // no new refusal for the inactive routes.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "extra"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void graphPermissionsFalseOnUnresolvableDeferredRoutesIsAccepted() {
    // CONTROL (inactive routes): with no tenant default and no endpoint data source on the page
    // endpoint, the page blocks, sitemap, statistics, hierarchy and portal catalogue all resolve
    // to nothing and run no query; 'store' is reached by INTERNAL alone through document routing
    // — accepted, with no new refusal for the inactive routes.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "page",
                        endpointWithLevels(Kind.PAGE, "/", null, Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "store"))),
                    null,
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void graphPermissionsFalseReachedByPublicViaPortalCatalogueAndInternalViaDocumentIsRefused() {
    // Approval 1, RED-FIRST evidence: with a portal endpoint and portal-source catalogue, the
    // catalogue query runs anonymously on the tenant default, so 'store' is reached by PUBLIC
    // through the catalogue (and the always-active sitemap/statistics on the same default) and by
    // INTERNAL through document routing — refused. The pre-approval validator counted neither.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "portal",
                        endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "store"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    "catalogue",
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'store'")
                    && v.contains("graph-permissions is false but 2 access levels reach it"));
  }

  @Test
  void graphPermissionsFalseOnConfigurationModePortalIsAccepted() {
    // CONTROL (turn-10 decision, option a): configuration-mode portal now counts PUBLIC on the
    // tenant default like the other modes. This fixture's default ('store') is undeclared, so the
    // contribution is harmless, and 'extra' is reached by INTERNAL alone through document
    // routing — accepted. The measured once-per-boot anonymous query behind this counting is
    // pinned in PortalIntegrationTest (security review turn 1, item 5).
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "portal",
                        endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "extra"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void graphPermissionsFalseReachedByPublicViaEnabledHierarchyAndInternalViaDocumentIsRefused() {
    // Approval 1, RED-FIRST evidence: with hierarchy.enabled true and a document endpoint present,
    // the thesaurus hierarchy runs anonymously on the tenant default through the document
    // registration, so 'store' is reached by PUBLIC (the hierarchy and the always-active default
    // routes share this source) and by INTERNAL through document routing — refused. The
    // pre-approval validator counted no deferred route and approved the fixture.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "store"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    new TenantProperties.HierarchyProperties(true, null, null))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'store'")
                    && v.contains("graph-permissions is false but 2 access levels reach it"));
  }

  @Test
  void graphPermissionsFalseOnDisabledHierarchyIsAccepted() {
    // CONTROL (hierarchy condition): with hierarchy.enabled false the hierarchy runs no query;
    // with an undeclared default the always-active default routes are harmless and 'extra' is
    // reached by INTERNAL alone through document routing — accepted.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "extra"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    new TenantProperties.HierarchyProperties(false, null, null))),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  // Security review turn 1 (2026-12-25): restored positive fan-out coverage, per-route evidence
  // through the package-private ConfigurationValidator.routeLevels seam, the non-SPARQL kind-gate
  // controls and the independent option-A proof.

  /**
   * A non-SPARQL data source declaring graph-permissions: false, with a valid mapping for its kind
   * (security review turn 1, item 3 controls).
   */
  private static DataSourceProperties nonSparqlStoreWithGraphPermissionsFalse(String kind) {
    return switch (kind) {
      case "csv" ->
          new DataSourceProperties(
              "csv",
              URI.create("classpath:/data.csv"),
              null,
              null,
              null,
              new DataSourceProperties.CsvMapping(
                  "https://example.org/id/{id}",
                  List.of(
                      new DataSourceProperties.ColumnMapping(
                          "id", "https://example.org/id", null, null, false))),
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
              false);
      case "json" ->
          new DataSourceProperties(
              "json",
              URI.create("classpath:/data.json"),
              null,
              null,
              null,
              null,
              new DataSourceProperties.JsonMapping(
                  "/items",
                  "https://example.org/id/{/id}",
                  List.of(
                      new DataSourceProperties.PointerMapping(
                          "/id", "https://example.org/id", null, null, false))),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              false);
      case "postgresql" ->
          new DataSourceProperties(
              "postgresql",
              URI.create("jdbc:postgresql://db.example.org:5432/mydb"),
              null,
              null,
              null,
              null,
              null,
              postgresqlMapping(),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              false);
      case "xml" ->
          new DataSourceProperties(
              "xml",
              URI.create("classpath:/data.xml"),
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              null,
              xmlMapping(),
              null,
              null,
              null,
              null,
              null,
              false);
      default -> throw new IllegalArgumentException("unsupported kind " + kind);
    };
  }

  /** The per-route contributions of one tenant to one source, through the package-private seam. */
  private static Map<QueryRoute, Set<String>> routesOf(
      String source, Map<String, DataSourceProperties> dataSources, TenantProperties tenant) {
    return ConfigurationValidator.routeLevels(source, dataSources, Map.of("example", tenant));
  }

  @Test
  void graphPermissionsFalseReachedByPublicViaFanOutAndInternalViaDocumentIsRefused() {
    // Security review turn 1 (item 1): restored positive fan-out coverage — the fan-out loop must
    // keep contributing PUBLIC, so a fan-out source that document routing also gives to INTERNAL
    // is refused with both levels named. Deleting the fan-out loop makes this test fail.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store", SPARQL_STORE,
                "other", SPARQL_STORE,
                "extra", storeWithGraphPermissions(false, Map.of())),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "extra")),
                        "search",
                        endpointWithLevels(Kind.SEARCH, "/search", "store", Map.of())),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    new TenantProperties.SearchSettingsProperties(
                        null, null, List.of("extra"), null),
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'extra'")
                    && v.contains("graph-permissions is false but 2 access levels reach it")
                    && v.contains("[INTERNAL, PUBLIC]"));
  }

  @Test
  void routeLevelsSitemapCountsPublicOnTheSparqlDefault() {
    // Security review turn 1 (item 2): the sitemap route's own contribution, asserted separately
    // from the statistics route on the same default source; disabling the sitemap route fails
    // this test and no other.
    Map<String, DataSourceProperties> dataSources =
        Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE);
    TenantProperties tenant =
        tenantWithRoutes(
            Map.of(
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT,
                    "/doc/{concept}/{id}",
                    "other",
                    Map.of("PUBLIC", "other", "INTERNAL", "other"))),
            "store",
            Map.of("employee", "INTERNAL"),
            null,
            null,
            null);
    Map<QueryRoute, Set<String>> routes = routesOf("store", dataSources, tenant);
    assertThat(routes.getOrDefault(QueryRoute.SITEMAP, Set.of())).containsExactly("PUBLIC");
    assertThat(routes.getOrDefault(QueryRoute.DOCUMENT_OR_COLLECTION, Set.of())).isEmpty();
  }

  @Test
  void routeLevelsStatisticsCountsPublicOnTheSparqlDefault() {
    // Item 2: the statistics route's own contribution, asserted separately from the sitemap
    // route; disabling the statistics route fails this test and no other.
    Map<String, DataSourceProperties> dataSources =
        Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE);
    TenantProperties tenant =
        tenantWithRoutes(
            Map.of(
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT,
                    "/doc/{concept}/{id}",
                    "other",
                    Map.of("PUBLIC", "other", "INTERNAL", "other"))),
            "store",
            Map.of("employee", "INTERNAL"),
            null,
            null,
            null);
    Map<QueryRoute, Set<String>> routes = routesOf("store", dataSources, tenant);
    assertThat(routes.getOrDefault(QueryRoute.STATISTICS, Set.of())).containsExactly("PUBLIC");
    assertThat(routes.getOrDefault(QueryRoute.DOCUMENT_OR_COLLECTION, Set.of())).isEmpty();
  }

  @Test
  void routeLevelsSitemapAndStatisticsAreEmptyWhenTheDefaultDoesNotResolve() {
    // Item 2 inactive evidence: with no tenant default the default routes run no query, while
    // document routing still reaches the source with INTERNAL (non-vacuous control).
    Map<String, DataSourceProperties> dataSources =
        Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE);
    TenantProperties tenant =
        tenantWithRoutes(
            Map.of(
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT,
                    "/doc/{concept}/{id}",
                    "other",
                    Map.of("PUBLIC", "other", "INTERNAL", "store"))),
            null,
            Map.of("employee", "INTERNAL"),
            null,
            null,
            null);
    Map<QueryRoute, Set<String>> routes = routesOf("store", dataSources, tenant);
    assertThat(routes.getOrDefault(QueryRoute.DOCUMENT_OR_COLLECTION, Set.of()))
        .containsExactly("INTERNAL");
    assertThat(routes.getOrDefault(QueryRoute.SITEMAP, Set.of())).isEmpty();
    assertThat(routes.getOrDefault(QueryRoute.STATISTICS, Set.of())).isEmpty();
  }

  @Test
  void routeLevelsPortalCatalogueCountsInCatalogueOrBothMode() {
    // Item 2 active/inactive evidence for the portal route in catalogue/both mode (behaviour
    // preserved from approval 1); configuration mode is pinned by the dedicated test below.
    Map<String, DataSourceProperties> dataSources =
        Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE);
    Map<String, EndpointProperties> endpoints =
        Map.of(
            "portal",
            endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
            "doc",
            endpointWithLevels(
                Kind.DOCUMENT,
                "/doc/{concept}/{id}",
                "other",
                Map.of("PUBLIC", "other", "INTERNAL", "other")));
    Map<QueryRoute, Set<String>> catalogue =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(
                endpoints, "store", Map.of("employee", "INTERNAL"), null, "catalogue", null));
    Map<QueryRoute, Set<String>> both =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(
                endpoints, "store", Map.of("employee", "INTERNAL"), null, "both", null));
    Map<QueryRoute, Set<String>> noPortalEndpoint =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(
                Map.of(
                    "doc",
                    endpointWithLevels(
                        Kind.DOCUMENT,
                        "/doc/{concept}/{id}",
                        "other",
                        Map.of("PUBLIC", "other", "INTERNAL", "other"))),
                "store",
                Map.of("employee", "INTERNAL"),
                null,
                "catalogue",
                null));
    assertThat(catalogue.getOrDefault(QueryRoute.PORTAL_CATALOGUE, Set.of()))
        .containsExactly("PUBLIC");
    assertThat(both.getOrDefault(QueryRoute.PORTAL_CATALOGUE, Set.of())).containsExactly("PUBLIC");
    assertThat(noPortalEndpoint.getOrDefault(QueryRoute.PORTAL_CATALOGUE, Set.of())).isEmpty();
  }

  @Test
  void routeLevelsPortalConfigurationModeCountsPublicOnTheSparqlDefault() {
    // Turn-10 decision (option a): configuration mode — including unset portal-source, which the
    // runtime defaults to configuration — counts PUBLIC on the tenant default like the other
    // modes (measured once-per-boot anonymous query, security review turn 1 item 5). Non-vacuous:
    // document routing still reaches the same source with INTERNAL. Disabling only the
    // configuration-mode contribution fails this test and no other.
    Map<String, DataSourceProperties> dataSources =
        Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE);
    Map<String, EndpointProperties> endpoints =
        Map.of(
            "portal",
            endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
            "doc",
            endpointWithLevels(
                Kind.DOCUMENT,
                "/doc/{concept}/{id}",
                "other",
                Map.of("PUBLIC", "other", "INTERNAL", "store")));
    Map<QueryRoute, Set<String>> configuration =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(
                endpoints, "store", Map.of("employee", "INTERNAL"), null, "configuration", null));
    Map<QueryRoute, Set<String>> unset =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(endpoints, "store", Map.of("employee", "INTERNAL"), null, null, null));
    assertThat(configuration.getOrDefault(QueryRoute.PORTAL_CATALOGUE, Set.of()))
        .containsExactly("PUBLIC");
    assertThat(configuration.getOrDefault(QueryRoute.DOCUMENT_OR_COLLECTION, Set.of()))
        .containsExactly("INTERNAL");
    assertThat(unset.getOrDefault(QueryRoute.PORTAL_CATALOGUE, Set.of())).containsExactly("PUBLIC");
  }

  @Test
  void routeLevelsPortalConfigurationModeIsEmptyWithoutAResolvableSource() {
    // Turn-10 inactive evidence: configuration mode with no tenant default runs no query (no
    // binding), while document routing still reaches the source with INTERNAL (non-vacuous).
    Map<String, DataSourceProperties> dataSources =
        Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE);
    Map<QueryRoute, Set<String>> routes =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(
                Map.of(
                    "portal",
                    endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
                    "doc",
                    endpointWithLevels(
                        Kind.DOCUMENT,
                        "/doc/{concept}/{id}",
                        "other",
                        Map.of("PUBLIC", "other", "INTERNAL", "store"))),
                null,
                Map.of("employee", "INTERNAL"),
                null,
                "configuration",
                null));
    assertThat(routes.getOrDefault(QueryRoute.DOCUMENT_OR_COLLECTION, Set.of()))
        .containsExactly("INTERNAL");
    assertThat(routes.getOrDefault(QueryRoute.PORTAL_CATALOGUE, Set.of())).isEmpty();
  }

  @Test
  void routeLevelsHierarchyCountsOnlyWhenEnabledWithADocumentEndpoint() {
    // Item 2 active/inactive evidence for the thesaurus hierarchy route.
    Map<String, DataSourceProperties> dataSources =
        Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE);
    Map<String, EndpointProperties> docOnly =
        Map.of(
            "doc",
            endpointWithLevels(
                Kind.DOCUMENT,
                "/doc/{concept}/{id}",
                "other",
                Map.of("PUBLIC", "other", "INTERNAL", "other")));
    Map<QueryRoute, Set<String>> enabled =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(
                docOnly,
                "store",
                Map.of("employee", "INTERNAL"),
                null,
                null,
                new TenantProperties.HierarchyProperties(true, null, null)));
    Map<QueryRoute, Set<String>> disabled =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(
                docOnly,
                "store",
                Map.of("employee", "INTERNAL"),
                null,
                null,
                new TenantProperties.HierarchyProperties(false, null, null)));
    Map<QueryRoute, Set<String>> noDocumentEndpoint =
        routesOf(
            "store",
            dataSources,
            tenantWithRoutes(
                // An explicit endpoint set without a document endpoint: an empty map would fall
                // back to the default endpoint set, which includes a document endpoint.
                Map.of("search", endpointWithLevels(Kind.SEARCH, "/search", "other", Map.of())),
                "store",
                Map.of("employee", "INTERNAL"),
                null,
                null,
                new TenantProperties.HierarchyProperties(true, null, null)));
    assertThat(enabled.getOrDefault(QueryRoute.HIERARCHY, Set.of())).containsExactly("PUBLIC");
    assertThat(disabled.getOrDefault(QueryRoute.HIERARCHY, Set.of())).isEmpty();
    assertThat(noDocumentEndpoint.getOrDefault(QueryRoute.HIERARCHY, Set.of())).isEmpty();
  }

  @Test
  void routeLevelsPageBlocksAndEventsDistinguishOverrideFromDefaultFallback() {
    // Item 2: the page-blocks and events routes contribute on the endpoint override source, on
    // the tenant default only when the endpoint names none, and on nothing when neither resolves.
    Map<String, DataSourceProperties> dataSources =
        Map.of(
            "store", storeWithGraphPermissions(false, Map.of()),
            "other", SPARQL_STORE,
            "extra", storeWithGraphPermissions(false, Map.of()));
    TenantProperties overrideTenant =
        tenantWithRoutes(
            Map.of(
                "page",
                endpointWithLevels(Kind.PAGE, "/", "extra", Map.of()),
                "events",
                endpointWithLevels(Kind.EVENTS, "/events", "extra", Map.of()),
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT,
                    "/doc/{concept}/{id}",
                    "other",
                    Map.of("PUBLIC", "other", "INTERNAL", "other"))),
            "store",
            Map.of("employee", "INTERNAL"),
            null,
            null,
            null);
    Map<QueryRoute, Set<String>> onExtra = routesOf("extra", dataSources, overrideTenant);
    Map<QueryRoute, Set<String>> onDefault = routesOf("store", dataSources, overrideTenant);
    assertThat(onExtra.getOrDefault(QueryRoute.PAGE_BLOCKS, Set.of())).containsExactly("PUBLIC");
    assertThat(onExtra.getOrDefault(QueryRoute.EVENTS, Set.of())).containsExactly("PUBLIC");
    assertThat(onDefault.getOrDefault(QueryRoute.PAGE_BLOCKS, Set.of())).isEmpty();
    assertThat(onDefault.getOrDefault(QueryRoute.EVENTS, Set.of())).isEmpty();
    TenantProperties fallbackTenant =
        tenantWithRoutes(
            Map.of(
                "page",
                endpointWithLevels(Kind.PAGE, "/", null, Map.of()),
                "events",
                endpointWithLevels(Kind.EVENTS, "/events", null, Map.of()),
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT,
                    "/doc/{concept}/{id}",
                    "other",
                    Map.of("PUBLIC", "other", "INTERNAL", "other"))),
            "store",
            Map.of("employee", "INTERNAL"),
            null,
            null,
            null);
    Map<QueryRoute, Set<String>> fallback = routesOf("store", dataSources, fallbackTenant);
    assertThat(fallback.getOrDefault(QueryRoute.PAGE_BLOCKS, Set.of())).containsExactly("PUBLIC");
    assertThat(fallback.getOrDefault(QueryRoute.EVENTS, Set.of())).containsExactly("PUBLIC");
    TenantProperties unresolvableTenant =
        tenantWithRoutes(
            Map.of(
                "page",
                endpointWithLevels(Kind.PAGE, "/", null, Map.of()),
                "events",
                endpointWithLevels(Kind.EVENTS, "/events", null, Map.of()),
                "doc",
                endpointWithLevels(
                    Kind.DOCUMENT,
                    "/doc/{concept}/{id}",
                    "other",
                    Map.of("PUBLIC", "other", "INTERNAL", "store"))),
            null,
            Map.of("employee", "INTERNAL"),
            null,
            null,
            null);
    Map<QueryRoute, Set<String>> unresolvable = routesOf("store", dataSources, unresolvableTenant);
    assertThat(unresolvable.getOrDefault(QueryRoute.DOCUMENT_OR_COLLECTION, Set.of()))
        .containsExactly("INTERNAL");
    assertThat(unresolvable.getOrDefault(QueryRoute.PAGE_BLOCKS, Set.of())).isEmpty();
    assertThat(unresolvable.getOrDefault(QueryRoute.EVENTS, Set.of())).isEmpty();
  }

  @Test
  void routeLevelsApprovalOneRoutesAreEmptyOnANonSparqlResolvedSource() {
    // Security review turn 1 (item 3) seam evidence: on a non-SPARQL resolved source the
    // approval-1 routes run no query (ApplicationConfig.dataSourceBindings creates bindings only
    // for kind sparql), so they contribute nothing — for every non-SPARQL kind.
    for (String kind : List.of("csv", "json", "postgresql", "xml")) {
      Map<String, DataSourceProperties> dataSources =
          Map.of(
              "store", nonSparqlStoreWithGraphPermissionsFalse(kind),
              "other", SPARQL_STORE,
              "extra", nonSparqlStoreWithGraphPermissionsFalse(kind));
      TenantProperties tenant =
          tenantWithRoutes(
              Map.of(
                  "page",
                  endpointWithLevels(Kind.PAGE, "/", "extra", Map.of()),
                  "events",
                  endpointWithLevels(Kind.EVENTS, "/events", "extra", Map.of()),
                  "portal",
                  endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
                  "doc",
                  endpointWithLevels(
                      Kind.DOCUMENT,
                      "/doc/{concept}/{id}",
                      "other",
                      Map.of("PUBLIC", "other", "INTERNAL", "store"))),
              "store",
              Map.of("employee", "INTERNAL"),
              null,
              "catalogue",
              new TenantProperties.HierarchyProperties(true, null, null));
      Map<QueryRoute, Set<String>> onDefault = routesOf("store", dataSources, tenant);
      Map<QueryRoute, Set<String>> onExtra = routesOf("extra", dataSources, tenant);
      assertThat(onDefault.getOrDefault(QueryRoute.DOCUMENT_OR_COLLECTION, Set.of()))
          .as("kind %s", kind)
          .containsExactly("INTERNAL");
      assertThat(onDefault.getOrDefault(QueryRoute.SITEMAP, Set.of()))
          .as("kind %s", kind)
          .isEmpty();
      assertThat(onDefault.getOrDefault(QueryRoute.STATISTICS, Set.of()))
          .as("kind %s", kind)
          .isEmpty();
      assertThat(onDefault.getOrDefault(QueryRoute.PORTAL_CATALOGUE, Set.of()))
          .as("kind %s", kind)
          .isEmpty();
      assertThat(onDefault.getOrDefault(QueryRoute.HIERARCHY, Set.of()))
          .as("kind %s", kind)
          .isEmpty();
      assertThat(onExtra.getOrDefault(QueryRoute.PAGE_BLOCKS, Set.of()))
          .as("kind %s", kind)
          .isEmpty();
      assertThat(onExtra.getOrDefault(QueryRoute.EVENTS, Set.of())).as("kind %s", kind).isEmpty();
    }
  }

  @Test
  void graphPermissionsFalseOnNonSparqlDefaultRoutesIsAccepted() {
    // Security review turn 1 (item 3) control: on a non-SPARQL tenant default the sitemap and
    // statistics routes run no query (no query binding), so the graph-permissions:false default
    // source is reached by INTERNAL alone through document routing — accepted for every kind.
    for (String kind : List.of("csv", "json", "postgresql", "xml")) {
      DataSourceProperties store = nonSparqlStoreWithGraphPermissionsFalse(kind);
      assertThat(store.graphPermissions()).as("kind %s helper pin", kind).isFalse();
      SpiegelProperties properties =
          new SpiegelProperties(
              Map.of("store", store, "other", SPARQL_STORE),
              Map.of(
                  "example",
                  tenantWithRoutes(
                      Map.of(
                          "doc",
                          endpointWithLevels(
                              Kind.DOCUMENT,
                              "/doc/{concept}/{id}",
                              "other",
                              Map.of("PUBLIC", "other", "INTERNAL", "store"))),
                      "store",
                      Map.of("employee", "INTERNAL"),
                      null,
                      null,
                      null)),
              List.of(),
              null,
              null);
      assertThat(ConfigurationValidator.validate(properties))
          .as("kind %s: no query runs on a non-SPARQL default", kind)
          .isEmpty();
    }
  }

  @Test
  void graphPermissionsFalseOnNonSparqlPageAndEventsOverrideIsAccepted() {
    // Item 3 control: page-blocks and events overrides on a non-SPARQL source run no query, so
    // the graph-permissions:false override source is reached by INTERNAL alone — accepted.
    for (String kind : List.of("csv", "json", "postgresql", "xml")) {
      SpiegelProperties properties =
          new SpiegelProperties(
              Map.of(
                  "store", SPARQL_STORE,
                  "other", SPARQL_STORE,
                  "extra", nonSparqlStoreWithGraphPermissionsFalse(kind)),
              Map.of(
                  "example",
                  tenantWithRoutes(
                      Map.of(
                          "page",
                          endpointWithLevels(Kind.PAGE, "/", "extra", Map.of()),
                          "events",
                          endpointWithLevels(Kind.EVENTS, "/events", "extra", Map.of()),
                          "doc",
                          endpointWithLevels(
                              Kind.DOCUMENT,
                              "/doc/{concept}/{id}",
                              "other",
                              Map.of("PUBLIC", "other", "INTERNAL", "extra"))),
                      "store",
                      Map.of("employee", "INTERNAL"),
                      null,
                      null,
                      null)),
              List.of(),
              null,
              null);
      assertThat(ConfigurationValidator.validate(properties))
          .as("kind %s: no query runs on a non-SPARQL page/events override", kind)
          .isEmpty();
    }
  }

  @Test
  void graphPermissionsFalseWithLevelCredentialKeysFiresOptionAWhenOptionBDoesNot() {
    // Security review turn 1 (item 6): the independent option-A rule still fires when the
    // option-B reachability rule does not — the deferred default-fallback routes reach 'store'
    // at PUBLIC only (one level), while level-credential-keys names two levels.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of(
                "store",
                storeWithGraphPermissions(false, Map.of("PUBLIC", "pub", "INTERNAL", "int")),
                "other",
                SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "page",
                        endpointWithLevels(Kind.PAGE, "/", null, Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "other"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    List<String> violations = ConfigurationValidator.validate(properties);
    assertThat(violations)
        .anyMatch(
            v ->
                v.contains("data source 'store'")
                    && v.contains("level-credential-keys names 2 access levels"));
    assertThat(violations).noneMatch(v -> v.contains("access levels reach it"));
  }

  @Test
  void graphPermissionsFalseOnConfigurationModePortalWithInternalDefaultIsRefused() {
    // Turn-10 decision (option a) end-to-end pin: configuration-mode portal (portal-source unset)
    // with a graph-permissions:false SPARQL default that document routing also gives to INTERNAL
    // is refused with both levels named. Honest scope note: the always-active sitemap/statistics
    // default routes also contribute PUBLIC on this default, so the refusal stands without the
    // portal contribution too; the portal contribution itself is pinned by
    // routeLevelsPortalConfigurationModeCountsPublicOnTheSparqlDefault and its mutation.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "portal",
                        endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "other", "INTERNAL", "store"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties))
        .anyMatch(
            v ->
                v.contains("data source 'store'")
                    && v.contains("graph-permissions is false but 2 access levels reach it")
                    && v.contains("[INTERNAL, PUBLIC]"));
  }

  @Test
  void graphPermissionsFalseOnConfigurationModePortalWithPublicOnlyIsAccepted() {
    // Turn-10 single-level control: configuration-mode portal with a graph-permissions:false
    // default that only PUBLIC reaches (document routing keeps INTERNAL on 'other') — one level,
    // accepted.
    SpiegelProperties properties =
        new SpiegelProperties(
            Map.of("store", storeWithGraphPermissions(false, Map.of()), "other", SPARQL_STORE),
            Map.of(
                "example",
                tenantWithRoutes(
                    Map.of(
                        "portal",
                        endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
                        "doc",
                        endpointWithLevels(
                            Kind.DOCUMENT,
                            "/doc/{concept}/{id}",
                            "other",
                            Map.of("PUBLIC", "store", "INTERNAL", "other"))),
                    "store",
                    Map.of("employee", "INTERNAL"),
                    null,
                    null,
                    null)),
            List.of(),
            null,
            null);

    assertThat(ConfigurationValidator.validate(properties)).isEmpty();
  }

  @Test
  void graphPermissionsFalseOnConfigurationModePortalWithNonSparqlDefaultIsAccepted() {
    // Turn-10 kind-gate control: configuration-mode portal on a non-SPARQL default runs no query
    // (no binding), so the graph-permissions:false default is reached by INTERNAL alone through
    // document routing — accepted for every non-SPARQL kind.
    for (String kind : List.of("csv", "json", "postgresql", "xml")) {
      SpiegelProperties properties =
          new SpiegelProperties(
              Map.of("store", nonSparqlStoreWithGraphPermissionsFalse(kind), "other", SPARQL_STORE),
              Map.of(
                  "example",
                  tenantWithRoutes(
                      Map.of(
                          "portal",
                          endpointWithLevels(Kind.PORTAL, "/portal", null, Map.of()),
                          "doc",
                          endpointWithLevels(
                              Kind.DOCUMENT,
                              "/doc/{concept}/{id}",
                              "other",
                              Map.of("PUBLIC", "other", "INTERNAL", "store"))),
                      "store",
                      Map.of("employee", "INTERNAL"),
                      null,
                      "configuration",
                      null)),
              List.of(),
              null,
              null);
      assertThat(ConfigurationValidator.validate(properties))
          .as("kind %s: configuration-mode portal runs no query on a non-SPARQL default", kind)
          .isEmpty();
    }
  }
}
