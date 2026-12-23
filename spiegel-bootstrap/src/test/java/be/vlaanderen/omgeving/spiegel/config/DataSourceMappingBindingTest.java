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
 */
class DataSourceMappingBindingTest {

  private static final String RDFS_LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String OWL_SAMEAS = "http://www.w3.org/2002/07/owl#sameAs";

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
            new DataSourceProperties.ColumnMapping("name", RDFS_LABEL, null, "nl", false));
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
            .withProperty("spiegel.data-sources.store.xml-mapping.mappings[2].iri", "true");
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
            new DataSourceProperties.XPathMapping("same-as", OWL_SAMEAS, null, null, true));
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
    assertThat(mapping.columns()).hasSize(2);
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
            new DataSourceProperties.XPathMapping("same-as", OWL_SAMEAS, null, null, true));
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

  private static DataSourceProperties bindDataSource(String yaml) throws IOException {
    PropertySource<?> source =
        new YamlPropertySourceLoader()
            .load("test.yml", new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)))
            .get(0);
    MockEnvironment environment = new MockEnvironment();
    environment.getPropertySources().addFirst(source);
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    return properties.dataSources().get("store");
  }
}
