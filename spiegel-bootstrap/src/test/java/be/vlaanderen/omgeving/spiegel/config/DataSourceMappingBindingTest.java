package be.vlaanderen.omgeving.spiegel.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mock.env.MockEnvironment;

/**
 * Regression tests for the binding of the nested mapping groups of a data source ({@code
 * trino-mapping} of feature 049, {@code xml-mapping} of feature 057, the id-column casts of
 * features 076 and 097, and {@code max-in-memory-rows} of feature 080). A nested record with a
 * canonical constructor and a convenience constructor binds only when the canonical constructor
 * carries {@code @ConstructorBinding}, as {@link DataSourceProperties.TrinoPoolProperties} does
 * (feature 071, ADR 0099); without the annotation the Binder leaves the whole group {@code null}
 * instead of failing, so the YAML group was silently ignored. The single-constructor mappings
 * ({@code mapping}, {@code postgresql-mapping}, {@code json-mapping}) bind without the annotation
 * and serve as the control.
 *
 * <p>Every literal component of the column and XPath mappings is asserted on both the {@code
 * MockEnvironment} and the real-YAML path: {@code datatype} with its lexical IRI, {@code language}
 * and {@code iri}. The compact-constructor default of an empty list when a present group omits its
 * list key is pinned as a binding concern; the validator consequence of that empty list is pinned
 * separately, on the bound properties, and is not confused with binding.
 */
class DataSourceMappingBindingTest {

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String OWL_SAMEAS = "http://www.w3.org/2002/07/owl#sameAs";
  private static final String XSD_INTEGER = "http://www.w3.org/2001/XMLSchema#integer";
  private static final String POPULATION = "https://example.org/ns/population";

  /**
   * A present {@code trino-mapping} group with both list keys ({@code columns}, {@code
   * id-column-casts}) absent.
   */
  private static final String TRINO_MAPPING_WITHOUT_LISTS_YAML =
      """
      spiegel:
        data-sources:
          store:
            kind: trino
            url: jdbc:trino://trino.example.org:8080/mycatalog
            trino-mapping:
              table: mycatalog.myschema.countries
              subject-template: "https://example.org/id/{code}"
      """;

  /** A present {@code xml-mapping} group with its {@code mappings} key absent. */
  private static final String XML_MAPPING_WITHOUT_MAPPINGS_YAML =
      """
      spiegel:
        data-sources:
          store:
            kind: xml
            url: classpath:/data/xml-store.xml
            xml-mapping:
              rows-xpath: /countries/country
              subject-template: "https://example.org/id/{code}"
      """;

  @Test
  void trinoMappingBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "trino")
            .withProperty(
                "spiegel.data-sources.store.url", "jdbc:trino://trino.example.org:8080/mycatalog")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.table", "mycatalog.myschema.countries")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.subject-template",
                "https://example.org/id/{code}")
            .withProperty("spiegel.data-sources.store.trino-mapping.columns[0].column", "code")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.columns[0].predicate",
                "https://example.org/ns/code")
            .withProperty("spiegel.data-sources.store.trino-mapping.columns[1].column", "name")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.columns[1].predicate", RDFS_LABEL)
            .withProperty("spiegel.data-sources.store.trino-mapping.columns[1].language", "nl")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.columns[2].column", "population")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.columns[2].predicate", POPULATION)
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.columns[2].datatype", XSD_INTEGER)
            .withProperty("spiegel.data-sources.store.trino-mapping.columns[3].column", "same-as")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.columns[3].predicate", OWL_SAMEAS)
            .withProperty("spiegel.data-sources.store.trino-mapping.columns[3].iri", "true")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.id-column-casts[0].column", "code")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.id-column-casts[0].type", "date")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.id-column-casts[1].column", "name")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.id-column-casts[1].type", "time")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.id-column-casts[2].column", "id")
            .withProperty(
                "spiegel.data-sources.store.trino-mapping.id-column-casts[2].type", "uuid");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    DataSourceProperties.TrinoMapping mapping =
        properties.dataSources().get("store").trinoMapping();
    assertThat(mapping).isNotNull();
    assertThat(mapping.table()).isEqualTo("mycatalog.myschema.countries");
    assertThat(mapping.subjectTemplate()).isEqualTo("https://example.org/id/{code}");
    assertThat(mapping.columns())
        .containsExactly(
            new DataSourceProperties.ColumnMapping(
                "code", "https://example.org/ns/code", null, null, false),
            new DataSourceProperties.ColumnMapping("name", RDFS_LABEL, null, "nl", false),
            new DataSourceProperties.ColumnMapping(
                "population", POPULATION, XSD_INTEGER, null, false),
            new DataSourceProperties.ColumnMapping("same-as", OWL_SAMEAS, null, null, true));
    assertThat(mapping.columns().get(2).datatype()).isEqualTo(XSD_INTEGER);
    assertThat(mapping.columns().get(2).language()).isNull();
    assertThat(mapping.columns().get(3).iri()).isTrue();
    assertThat(mapping.idColumnCasts())
        .containsExactly(
            new DataSourceProperties.IdColumnCastProperties("code", "date"),
            new DataSourceProperties.IdColumnCastProperties("name", "time"),
            new DataSourceProperties.IdColumnCastProperties("id", "uuid"));
  }

  @Test
  void xmlMappingBindsFromTheYamlKeys() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "xml")
            .withProperty("spiegel.data-sources.store.url", "classpath:/data/xml-store.xml")
            .withProperty("spiegel.data-sources.store.xml-mapping.rows-xpath", "/countries/country")
            .withProperty(
                "spiegel.data-sources.store.xml-mapping.subject-template",
                "https://example.org/id/{code}")
            .withProperty("spiegel.data-sources.store.xml-mapping.max-in-memory-rows", "50000")
            .withProperty("spiegel.data-sources.store.xml-mapping.mappings[0].xpath", "code")
            .withProperty(
                "spiegel.data-sources.store.xml-mapping.mappings[0].predicate",
                "https://example.org/ns/code")
            .withProperty("spiegel.data-sources.store.xml-mapping.mappings[1].xpath", "name")
            .withProperty(
                "spiegel.data-sources.store.xml-mapping.mappings[1].predicate", RDFS_LABEL)
            .withProperty("spiegel.data-sources.store.xml-mapping.mappings[1].language", "en")
            .withProperty("spiegel.data-sources.store.xml-mapping.mappings[2].xpath", "same-as")
            .withProperty(
                "spiegel.data-sources.store.xml-mapping.mappings[2].predicate", OWL_SAMEAS)
            .withProperty("spiegel.data-sources.store.xml-mapping.mappings[2].iri", "true")
            .withProperty("spiegel.data-sources.store.xml-mapping.mappings[3].xpath", "population")
            .withProperty(
                "spiegel.data-sources.store.xml-mapping.mappings[3].predicate", POPULATION)
            .withProperty(
                "spiegel.data-sources.store.xml-mapping.mappings[3].datatype", XSD_INTEGER);
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    DataSourceProperties.XmlMapping mapping = properties.dataSources().get("store").xmlMapping();
    assertThat(mapping).isNotNull();
    assertThat(mapping.rowsXpath()).isEqualTo("/countries/country");
    assertThat(mapping.subjectTemplate()).isEqualTo("https://example.org/id/{code}");
    assertThat(mapping.maxInMemoryRows()).isEqualTo(50000);
    assertThat(mapping.mappings())
        .containsExactly(
            new DataSourceProperties.XPathMapping(
                "code", "https://example.org/ns/code", null, null, false),
            new DataSourceProperties.XPathMapping("name", RDFS_LABEL, null, "en", false),
            new DataSourceProperties.XPathMapping("same-as", OWL_SAMEAS, null, null, true),
            new DataSourceProperties.XPathMapping(
                "population", POPULATION, XSD_INTEGER, null, false));
    assertThat(mapping.mappings().get(3).datatype()).isEqualTo(XSD_INTEGER);
    assertThat(mapping.mappings().get(3).language()).isNull();
  }

  @Test
  void trinoMappingBindsFromARealYamlDocument() throws IOException {
    String yaml =
        """
        spiegel:
          data-sources:
            store:
              kind: trino
              url: jdbc:trino://trino.example.org:8080/mycatalog
              trino-mapping:
                table: mycatalog.myschema.countries
                subject-template: "https://example.org/id/{code}"
                columns:
                  - column: code
                    predicate: "https://example.org/ns/code"
                  - column: name
                    predicate: "http://www.w3.org/2000/01/rdf-schema#label"
                    language: nl
                  - column: population
                    predicate: "https://example.org/ns/population"
                    datatype: "http://www.w3.org/2001/XMLSchema#integer"
                  - column: same-as
                    predicate: "http://www.w3.org/2002/07/owl#sameAs"
                    iri: true
                id-column-casts:
                  - column: code
                    type: date
                  - column: name
                    type: time
                  - column: id
                    type: uuid
        """;
    DataSourceProperties.TrinoMapping mapping = bindDataSource(yaml).trinoMapping();
    assertThat(mapping).isNotNull();
    assertThat(mapping.table()).isEqualTo("mycatalog.myschema.countries");
    assertThat(mapping.subjectTemplate()).isEqualTo("https://example.org/id/{code}");
    assertThat(mapping.columns())
        .containsExactly(
            new DataSourceProperties.ColumnMapping(
                "code", "https://example.org/ns/code", null, null, false),
            new DataSourceProperties.ColumnMapping("name", RDFS_LABEL, null, "nl", false),
            new DataSourceProperties.ColumnMapping(
                "population", POPULATION, XSD_INTEGER, null, false),
            new DataSourceProperties.ColumnMapping("same-as", OWL_SAMEAS, null, null, true));
    assertThat(mapping.columns().get(2).datatype()).isEqualTo(XSD_INTEGER);
    assertThat(mapping.columns().get(2).language()).isNull();
    assertThat(mapping.columns().get(3).iri()).isTrue();
    assertThat(mapping.idColumnCasts())
        .containsExactly(
            new DataSourceProperties.IdColumnCastProperties("code", "date"),
            new DataSourceProperties.IdColumnCastProperties("name", "time"),
            new DataSourceProperties.IdColumnCastProperties("id", "uuid"));
  }

  @Test
  void xmlMappingBindsFromARealYamlDocument() throws IOException {
    String yaml =
        """
        spiegel:
          data-sources:
            store:
              kind: xml
              url: classpath:/data/xml-store.xml
              xml-mapping:
                rows-xpath: /countries/country
                subject-template: "https://example.org/id/{code}"
                max-in-memory-rows: 50000
                mappings:
                  - xpath: code
                    predicate: "https://example.org/ns/code"
                  - xpath: name
                    predicate: "http://www.w3.org/2000/01/rdf-schema#label"
                    language: en
                  - xpath: same-as
                    predicate: "http://www.w3.org/2002/07/owl#sameAs"
                    iri: true
                  - xpath: population
                    predicate: "https://example.org/ns/population"
                    datatype: "http://www.w3.org/2001/XMLSchema#integer"
        """;
    DataSourceProperties.XmlMapping mapping = bindDataSource(yaml).xmlMapping();
    assertThat(mapping).isNotNull();
    assertThat(mapping.rowsXpath()).isEqualTo("/countries/country");
    assertThat(mapping.subjectTemplate()).isEqualTo("https://example.org/id/{code}");
    assertThat(mapping.maxInMemoryRows()).isEqualTo(50000);
    assertThat(mapping.mappings())
        .containsExactly(
            new DataSourceProperties.XPathMapping(
                "code", "https://example.org/ns/code", null, null, false),
            new DataSourceProperties.XPathMapping("name", RDFS_LABEL, null, "en", false),
            new DataSourceProperties.XPathMapping("same-as", OWL_SAMEAS, null, null, true),
            new DataSourceProperties.XPathMapping(
                "population", POPULATION, XSD_INTEGER, null, false));
    assertThat(mapping.mappings().get(3).datatype()).isEqualTo(XSD_INTEGER);
    assertThat(mapping.mappings().get(3).language()).isNull();
  }

  @Test
  void trinoMappingWithAbsentListsBindsEmptyLists() throws IOException {
    DataSourceProperties.TrinoMapping mapping =
        bindDataSource(TRINO_MAPPING_WITHOUT_LISTS_YAML).trinoMapping();
    assertThat(mapping).isNotNull();
    assertThat(mapping.table()).isEqualTo("mycatalog.myschema.countries");
    assertThat(mapping.subjectTemplate()).isEqualTo("https://example.org/id/{code}");
    assertThat(mapping.columns()).isEmpty();
    assertThat(mapping.idColumnCasts()).isEmpty();
  }

  @Test
  void xmlMappingWithAbsentMappingsBindsAnEmptyList() throws IOException {
    DataSourceProperties.XmlMapping mapping =
        bindDataSource(XML_MAPPING_WITHOUT_MAPPINGS_YAML).xmlMapping();
    assertThat(mapping).isNotNull();
    assertThat(mapping.rowsXpath()).isEqualTo("/countries/country");
    assertThat(mapping.subjectTemplate()).isEqualTo("https://example.org/id/{code}");
    assertThat(mapping.mappings()).isEmpty();
    assertThat(mapping.maxInMemoryRows()).isNull();
  }

  /**
   * The validator consequence of the bound empty list, pinned separately from the binding
   * assertions of {@link #trinoMappingWithAbsentListsBindsEmptyLists()}: the group is present, so
   * the validator reports the empty column list, not a missing mapping.
   */
  @Test
  void boundTrinoMappingWithoutColumnsIsRefusedByTheValidator() throws IOException {
    List<String> violations =
        ConfigurationValidator.validate(bindProperties(TRINO_MAPPING_WITHOUT_LISTS_YAML));
    assertThat(violations)
        .anyMatch(v -> v.contains("the trino mapping has no column mappings (FR-DS-02)"))
        .noneMatch(v -> v.contains("kind trino requires a trino-mapping"));
  }

  /**
   * The validator consequence of the bound empty list, pinned separately from the binding
   * assertions of {@link #xmlMappingWithAbsentMappingsBindsAnEmptyList()}: the group is present, so
   * the validator reports the empty XPath mapping list, not a missing mapping.
   */
  @Test
  void boundXmlMappingWithoutMappingsIsRefusedByTheValidator() throws IOException {
    List<String> violations =
        ConfigurationValidator.validate(bindProperties(XML_MAPPING_WITHOUT_MAPPINGS_YAML));
    assertThat(violations)
        .anyMatch(v -> v.contains("the xml-mapping has no XPath mappings (FR-DS-02)"))
        .noneMatch(v -> v.contains("kind xml requires an xml-mapping"));
  }

  @Test
  void singleConstructorMappingsBindWithoutTheAnnotation() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.csv.kind", "csv")
            .withProperty("spiegel.data-sources.csv.url", "classpath:/store.csv")
            .withProperty(
                "spiegel.data-sources.csv.mapping.subject-template",
                "https://example.org/id/{col1}")
            .withProperty("spiegel.data-sources.csv.mapping.columns[0].column", "col1")
            .withProperty(
                "spiegel.data-sources.csv.mapping.columns[0].predicate",
                "https://example.org/ns/col1")
            .withProperty("spiegel.data-sources.pg.kind", "postgresql")
            .withProperty("spiegel.data-sources.pg.url", "jdbc:postgresql://db.example.org/mydb")
            .withProperty("spiegel.data-sources.pg.postgresql-mapping.table", "countries")
            .withProperty(
                "spiegel.data-sources.pg.postgresql-mapping.subject-template",
                "https://example.org/id/{code}")
            .withProperty("spiegel.data-sources.pg.postgresql-mapping.columns[0].column", "code")
            .withProperty(
                "spiegel.data-sources.pg.postgresql-mapping.columns[0].predicate",
                "https://example.org/ns/code")
            .withProperty("spiegel.data-sources.json.kind", "json")
            .withProperty("spiegel.data-sources.json.url", "classpath:/store.json")
            .withProperty("spiegel.data-sources.json.json-mapping.rows-pointer", "/items")
            .withProperty(
                "spiegel.data-sources.json.json-mapping.subject-template",
                "https://example.org/id/{/id}")
            .withProperty("spiegel.data-sources.json.json-mapping.mappings[0].pointer", "/id")
            .withProperty(
                "spiegel.data-sources.json.json-mapping.mappings[0].predicate",
                "https://example.org/ns/id");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    assertThat(properties.dataSources().get("csv").mapping()).isNotNull();
    assertThat(properties.dataSources().get("csv").mapping().columns()).hasSize(1);
    assertThat(properties.dataSources().get("pg").postgresqlMapping()).isNotNull();
    assertThat(properties.dataSources().get("pg").postgresqlMapping().table())
        .isEqualTo("countries");
    assertThat(properties.dataSources().get("json").jsonMapping()).isNotNull();
    assertThat(properties.dataSources().get("json").jsonMapping().rowsPointer())
        .isEqualTo("/items");
  }

  @Test
  void nestedMappingsAreAbsentWhenNotConfigured() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "trino")
            .withProperty(
                "spiegel.data-sources.store.url", "jdbc:trino://trino.example.org:8080/mycatalog");
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    DataSourceProperties dataSource = properties.dataSources().get("store");
    assertThat(dataSource.trinoMapping()).isNull();
    assertThat(dataSource.xmlMapping()).isNull();
  }

  @Test
  void convenienceConstructorsKeepTheirBehaviour() {
    DataSourceProperties.TrinoMapping trinoMapping =
        new DataSourceProperties.TrinoMapping(
            "countries",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.ColumnMapping(
                    "code", "https://example.org/ns/code", null, null, false)));
    assertThat(trinoMapping.idColumnCasts()).isEmpty();
    DataSourceProperties.XmlMapping xmlMapping =
        new DataSourceProperties.XmlMapping(
            "/countries/country",
            "https://example.org/id/{code}",
            List.of(
                new DataSourceProperties.XPathMapping(
                    "code", "https://example.org/ns/code", null, null)));
    assertThat(xmlMapping.maxInMemoryRows()).isNull();
    assertThat(xmlMapping.mappings().get(0).iri()).isFalse();
  }

  private static SpiegelProperties bindProperties(String yaml) throws IOException {
    PropertySource<?> source =
        new YamlPropertySourceLoader()
            .load("test.yml", new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)))
            .get(0);
    MockEnvironment environment = new MockEnvironment();
    environment.getPropertySources().addFirst(source);
    return Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
  }

  private static DataSourceProperties bindDataSource(String yaml) throws IOException {
    return bindProperties(yaml).dataSources().get("store");
  }
}
