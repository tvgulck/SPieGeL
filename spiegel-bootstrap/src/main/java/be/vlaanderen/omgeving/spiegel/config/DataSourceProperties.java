package be.vlaanderen.omgeving.spiegel.config;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * A read-only data source, declared once under {@code spiegel.data-sources} and shared between
 * tenants.
 *
 * @param kind the kind of store; {@code sparql} (feature 001), {@code csv} (feature 043, FR-DS-02)
 *     {@code json} (feature 045, FR-DS-02), {@code postgresql} (feature 046, FR-DS-02), {@code
 *     trino} (feature 049, FR-DS-02) and {@code xml} (feature 057, FR-DS-02) are supported
 * @param url the URL of the data source, for example a SPARQL endpoint; for kinds {@code csv},
 *     {@code json} and {@code xml} a file path or a {@code classpath:} location of the file; for
 *     kinds {@code postgresql} and {@code trino} a JDBC URL, e.g. {@code
 *     jdbc:postgresql://db.example.org:5432/mydb} or {@code
 *     jdbc:trino://trino.example.org:8080/mycatalog}
 * @param credentialKey key of the read-only credentials in the platform's secret store (ADR 0028,
 *     decision 6); never the secret itself. Used for callers at the {@code public} level, and as
 *     the fallback for levels without their own key. For kinds {@code postgresql} (feature 046) and
 *     {@code trino} (feature 049) the resolved {@code username:password} secret supplies the JDBC
 *     user and password
 * @param timeout time-out per query; defaults to 10 seconds (spec 001, AC-5.5)
 * @param levelCredentialKeys per-access-level credential keys (FR-AC-03): access level name (e.g.
 *     {@code INTERNAL}) to a key in the secret store; a caller at a level uses that level's
 *     read-only credentials, falling back to {@code credentialKey}
 * @param mapping the column-to-predicate mapping of a {@code csv} data source (feature 043,
 *     FR-DS-02); {@code null} for other kinds. Appended at the END of the record, per the
 *     insertion-position rule
 * @param jsonMapping the pointer-to-predicate mapping of a {@code json} data source (feature 045,
 *     FR-DS-02); {@code null} for other kinds. Appended at the END of the record, per the
 *     insertion-position rule; a separate component next to {@code mapping}, so the csv mapping
 *     keeps working unchanged (ADR 0072)
 * @param postgresqlMapping the table mapping of a {@code postgresql} data source (feature 046,
 *     FR-DS-02, phase 1): the table to read, the subject-template and the column-to-predicate
 *     mappings; {@code null} for other kinds. Appended at the END of the record, per the
 *     insertion-position rule
 * @param reloadSeconds the minimum number of seconds between modification checks of a {@code csv},
 *     {@code json} or {@code xml} file (feature 050, FR-DS-02, phase 2; feature 057 for {@code
 *     xml}): when set, the file is re-read when its modification time changed, so edits appear
 *     without a restart; {@code 0} checks on every query; {@code null} (the default) keeps the
 *     read-once-at-boot behaviour of phase 1 and is ignored for other kinds. Appended at the END of
 *     the record, per the insertion-position rule
 * @param trinoMapping the table mapping of a {@code trino} data source (feature 049, FR-DS-02,
 *     phase 1): the table to read, the subject-template and the column-to-predicate mappings;
 *     {@code null} for other kinds. Appended at the END of the record, per the insertion-position
 *     rule
 * @param xmlMapping the XPath-to-predicate mapping of an {@code xml} data source (feature 057,
 *     FR-DS-02, phase 1): the rows XPath that selects the record elements, the subject-template and
 *     the XPath-to-predicate mappings; {@code null} for other kinds. Appended at the END of the
 *     record, per the insertion-position rule
 * @param postgresqlPool the connection-pool settings of a {@code postgresql} data source (feature
 *     071, ADR 0099), exposing the module-local defaults of {@code PostgresqlPoolOptions} (feature
 *     063, ADR 0091; eviction, feature 070, ADR 0098) as YAML under {@code postgresql-pool}; {@code
 *     null} for other kinds and for a source that configures none, in which case the documented
 *     defaults apply. Appended at the END of the record, per the insertion-position rule
 * @param trinoPool the connection-pool settings of a {@code trino} data source (feature 071, ADR
 *     0099), exposing the module-local defaults of {@code TrinoPoolConfig} (feature 064, ADR 0092;
 *     eviction, feature 070, ADR 0098) as YAML under {@code trino-pool}; {@code null} for other
 *     kinds and for a source that configures none, in which case the documented defaults apply.
 *     Appended at the END of the record, per the insertion-position rule
 * @param csvMaxInMemoryRows the maximum number of data rows of a {@code csv} data source held in
 *     memory before queries stream the file instead (feature 071, ADR 0099), exposing the
 *     module-local {@code CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS} (feature 065, ADR 0093) as YAML
 *     under {@code csv-max-in-memory-rows}; {@code null} when not configured, in which case the
 *     documented default applies. Appended at the END of the record, per the insertion-position
 *     rule
 * @param jsonStreamThresholdBytes the size in bytes above which a file-based {@code json} data
 *     source is streamed instead of read into memory (feature 071, ADR 0099), exposing the
 *     module-local {@code JsonReaderSettings} threshold (feature 066, ADR 0094) as YAML under
 *     {@code json-stream-threshold-bytes}; {@code null} when not configured, in which case the
 *     settings resolve as before (system property, environment variable, documented default).
 *     Appended at the END of the record, per the insertion-position rule
 * @param emissionOrder whether this verified SPARQL data source may capture explicit
 *     query-collection member order; {@code null} and {@code false} mean unverified and keep the
 *     existing behaviour. Only meaningful for {@code kind: sparql}. Appended at the END of the
 *     record, per the insertion-position rule
 * @param graphPermissions whether this data source enforces graph permissions (ADR 0011, decisions
 *     6-7): {@code true} for a store whose account per level reads only that level's graphs, {@code
 *     false} for a store without them. {@code null} means undeclared and keeps today's behaviour;
 *     the start-up rule that refuses a source without graph permissions shared by several access
 *     levels applies only to an explicit {@code false}. Appended at the END of the record, per the
 *     insertion-position rule
 */
public record DataSourceProperties(
    String kind,
    URI url,
    String credentialKey,
    Duration timeout,
    Map<String, String> levelCredentialKeys,
    CsvMapping mapping,
    JsonMapping jsonMapping,
    PostgresqlMapping postgresqlMapping,
    Integer reloadSeconds,
    TrinoMapping trinoMapping,
    XmlMapping xmlMapping,
    PostgresqlPoolProperties postgresqlPool,
    TrinoPoolProperties trinoPool,
    Integer csvMaxInMemoryRows,
    Long jsonStreamThresholdBytes,
    Boolean emissionOrder,
    Boolean graphPermissions) {

  @ConstructorBinding
  public DataSourceProperties {
    if (timeout == null) {
      timeout = Duration.ofSeconds(10);
    }
    if (levelCredentialKeys == null) {
      levelCredentialKeys = Map.of();
    }
    if (emissionOrder == null) {
      emissionOrder = false;
    }
    // graphPermissions is deliberately NOT defaulted: null means undeclared and keeps today's
    // behaviour (ADR 0011, decisions 6-7, as implemented in the tech-ontop follow-up).
  }

  /**
   * Kept so existing callers compile unchanged: emission order is unverified and therefore false,
   * and graph permissions are undeclared.
   */
  public DataSourceProperties(
      String kind,
      URI url,
      String credentialKey,
      Duration timeout,
      Map<String, String> levelCredentialKeys,
      CsvMapping mapping,
      JsonMapping jsonMapping,
      PostgresqlMapping postgresqlMapping,
      Integer reloadSeconds,
      TrinoMapping trinoMapping,
      XmlMapping xmlMapping,
      PostgresqlPoolProperties postgresqlPool,
      TrinoPoolProperties trinoPool,
      Integer csvMaxInMemoryRows,
      Long jsonStreamThresholdBytes) {
    this(
        kind,
        url,
        credentialKey,
        timeout,
        levelCredentialKeys,
        mapping,
        jsonMapping,
        postgresqlMapping,
        reloadSeconds,
        trinoMapping,
        xmlMapping,
        postgresqlPool,
        trinoPool,
        csvMaxInMemoryRows,
        jsonStreamThresholdBytes,
        null,
        null);
  }

  /**
   * Kept so existing callers of the previous canonical signature compile unchanged: graph
   * permissions are undeclared.
   */
  public DataSourceProperties(
      String kind,
      URI url,
      String credentialKey,
      Duration timeout,
      Map<String, String> levelCredentialKeys,
      CsvMapping mapping,
      JsonMapping jsonMapping,
      PostgresqlMapping postgresqlMapping,
      Integer reloadSeconds,
      TrinoMapping trinoMapping,
      XmlMapping xmlMapping,
      PostgresqlPoolProperties postgresqlPool,
      TrinoPoolProperties trinoPool,
      Integer csvMaxInMemoryRows,
      Long jsonStreamThresholdBytes,
      Boolean emissionOrder) {
    this(
        kind,
        url,
        credentialKey,
        timeout,
        levelCredentialKeys,
        mapping,
        jsonMapping,
        postgresqlMapping,
        reloadSeconds,
        trinoMapping,
        xmlMapping,
        postgresqlPool,
        trinoPool,
        csvMaxInMemoryRows,
        jsonStreamThresholdBytes,
        emissionOrder,
        null);
  }

  /**
   * The declarative mapping of a CSV file to Linked Data (feature 043, FR-DS-02): the subject
   * template renders the subject IRI of every row, the column mappings turn cell values into
   * triples.
   *
   * @param subjectTemplate the subject IRI template of a row, with {@code {column}} placeholders
   *     replaced by the row's cell values, e.g. {@code https://example.org/id/{col1}}
   * @param columns the column-to-predicate mappings; at least one
   */
  public record CsvMapping(String subjectTemplate, List<ColumnMapping> columns) {

    public CsvMapping {
      if (columns == null) {
        columns = List.of();
      }
    }
  }

  /**
   * The declarative mapping of a PostgreSQL table to Linked Data (feature 046, FR-DS-02, phase 1):
   * the subject template renders the subject IRI of every row, the column mappings turn column
   * values into triples. Phase 1 is single-table and read-only.
   *
   * @param table the name of the table to read, optionally schema-qualified ({@code schema.table})
   * @param subjectTemplate the subject IRI template of a row, with {@code {column}} placeholders
   *     replaced by the row's column values, e.g. {@code https://example.org/id/{code}}; the
   *     placeholders double as the id columns of the lookup ({@code WHERE <column> = ?})
   * @param columns the column-to-predicate mappings; at least one
   */
  public record PostgresqlMapping(
      String table, String subjectTemplate, List<ColumnMapping> columns) {

    public PostgresqlMapping {
      if (columns == null) {
        columns = List.of();
      }
    }
  }

  /**
   * The declarative mapping of a Trino table to Linked Data (feature 049, FR-DS-02, phase 1): the
   * subject template renders the subject IRI of every row, the column mappings turn column values
   * into triples. Phase 1 is single-table and read-only.
   *
   * @param table the name of the table to read, fully qualified ({@code catalog.schema.table}) or
   *     schema-qualified ({@code schema.table})
   * @param subjectTemplate the subject IRI template of a row, with {@code {column}} placeholders
   *     replaced by the row's column values, e.g. {@code https://example.org/id/{code}}; the
   *     placeholders double as the id columns of the lookup ({@code WHERE <column> = ?})
   * @param columns the column-to-predicate mappings; at least one
   * @param idColumnCasts the explicit casts of the id columns of the lookup (feature 076, ADR
   *     0104); empty by default, appended at the END of the record per the insertion-position rule
   */
  public record TrinoMapping(
      String table,
      String subjectTemplate,
      List<ColumnMapping> columns,
      List<IdColumnCastProperties> idColumnCasts) {

    @ConstructorBinding
    public TrinoMapping {
      if (columns == null) {
        columns = List.of();
      }
      if (idColumnCasts == null) {
        idColumnCasts = List.of();
      }
    }

    /** Kept so existing callers compile unchanged: a mapping without id-column casts. */
    public TrinoMapping(String table, String subjectTemplate, List<ColumnMapping> columns) {
      this(table, subjectTemplate, columns, List.of());
    }
  }

  /**
   * One explicit cast of an id column of a Trino lookup (feature 076, ADR 0104): the SQL type the
   * placeholder value is cast to, e.g. {@code bigint} or {@code decimal(10,2)}.
   *
   * @param column the id column the cast applies to: one of the {@code {column}} placeholders of
   *     the subject template
   * @param type the SQL type name to cast the placeholder value to
   */
  public record IdColumnCastProperties(String column, String type) {}

  /**
   * One column-to-predicate mapping (features 043, 046 and 049, FR-DS-02): a non-empty value of the
   * column becomes a literal triple with the configured predicate, or — when {@code iri} is {@code
   * true} (feature 050, FR-DS-02, phase 2) — a triple whose object is the IRI resource the value
   * names. Shared by the {@code csv}, {@code postgresql} and {@code trino} mappings.
   *
   * @param column the name of the CSV column (the header record), the PostgreSQL column or the
   *     Trino column
   * @param predicate the predicate IRI of the triple
   * @param datatype the optional datatype IRI of the literal; mutually exclusive with {@code
   *     language}; ignored when {@code iri} is {@code true}
   * @param language the optional language tag of the literal; mutually exclusive with {@code
   *     datatype}; ignored when {@code iri} is {@code true}
   * @param iri when {@code true}, a non-blank value becomes the IRI resource of the triple's object
   *     instead of a literal (feature 050); {@code false} by default. Appended at the END of the
   *     record, per the insertion-position rule
   */
  public record ColumnMapping(
      String column, String predicate, String datatype, String language, boolean iri) {}

  /**
   * The declarative mapping of a JSON file to Linked Data (feature 045, FR-DS-02): the rows pointer
   * selects the array that holds the records, the subject template renders the subject IRI of every
   * record, the pointer mappings turn value nodes into triples.
   *
   * @param rowsPointer the JSONPointer to the array holding the records, e.g. {@code /items}
   * @param subjectTemplate the subject IRI template of a record, with {@code {pointer}}
   *     placeholders replaced by the record's value at that JSONPointer, e.g. {@code
   *     https://example.org/id/{/id}}
   * @param mappings the pointer-to-predicate mappings; at least one
   */
  public record JsonMapping(
      String rowsPointer, String subjectTemplate, List<PointerMapping> mappings) {

    public JsonMapping {
      if (mappings == null) {
        mappings = List.of();
      }
    }
  }

  /**
   * One pointer-to-predicate mapping (feature 045, FR-DS-02): a present, non-empty value node at
   * the pointer becomes a literal triple with the configured predicate, or — when {@code iri} is
   * {@code true} (feature 050, FR-DS-02, phase 2) — a triple whose object is the IRI resource the
   * value names.
   *
   * @param pointer the JSONPointer to the value inside a record, e.g. {@code /name} or {@code
   *     /address/city}
   * @param predicate the predicate IRI of the triple
   * @param datatype the optional datatype IRI of the literal; mutually exclusive with {@code
   *     language}; ignored when {@code iri} is {@code true}
   * @param language the optional language tag of the literal; mutually exclusive with {@code
   *     datatype}; ignored when {@code iri} is {@code true}
   * @param iri when {@code true}, a non-blank value becomes the IRI resource of the triple's object
   *     instead of a literal (feature 050); {@code false} by default. Appended at the END of the
   *     record, per the insertion-position rule
   */
  public record PointerMapping(
      String pointer, String predicate, String datatype, String language, boolean iri) {}

  /**
   * The declarative mapping of an XML file to Linked Data (feature 057, FR-DS-02, phase 1; feature
   * 080, phase 2): the rows XPath selects the elements that hold the records, the subject template
   * renders the subject IRI of every record, the XPath mappings turn value nodes into triples.
   *
   * @param rowsXpath the XPath that selects the record elements, e.g. {@code /countries/country}
   * @param subjectTemplate the subject IRI template of a record, with {@code {xpath}} placeholders
   *     replaced by the record's value at that XPath (evaluated relative to the record element),
   *     e.g. {@code https://example.org/id/{code}}
   * @param mappings the XPath-to-predicate mappings; at least one
   * @param maxInMemoryRows the maximum number of record elements of an {@code xml} data source held
   *     in memory before queries stream the file instead (feature 080, FR-DS-02, phase 2), exposing
   *     the module-local {@code XmlTable.DEFAULT_MAX_IN_MEMORY_ROWS} (ADR 0108) as YAML under
   *     {@code xml-mapping.max-in-memory-rows}; {@code null} when not configured, in which case the
   *     documented default applies. Appended at the END of the record, per the insertion-position
   *     rule
   */
  public record XmlMapping(
      String rowsXpath,
      String subjectTemplate,
      List<XPathMapping> mappings,
      Integer maxInMemoryRows) {

    @ConstructorBinding
    public XmlMapping {
      if (mappings == null) {
        mappings = List.of();
      }
    }

    /** Kept so existing callers compile unchanged: a mapping without an explicit threshold. */
    public XmlMapping(String rowsXpath, String subjectTemplate, List<XPathMapping> mappings) {
      this(rowsXpath, subjectTemplate, mappings, null);
    }
  }

  /**
   * One XPath-to-predicate mapping (feature 057, FR-DS-02, phase 1; feature 080, phase 2): a
   * present, non-empty value at the XPath — evaluated relative to the record element, so a nested
   * path such as {@code capital/name} or an attribute such as {@code @code} works — becomes a
   * literal triple with the configured predicate, or — when {@code iri} is {@code true} — a triple
   * whose object is the IRI resource the value names.
   *
   * @param xpath the XPath to the value inside a record, e.g. {@code name}, {@code capital/name} or
   *     {@code @code}
   * @param predicate the predicate IRI of the triple
   * @param datatype the optional datatype IRI of the literal; mutually exclusive with {@code
   *     language}; ignored when {@code iri} is {@code true}
   * @param language the optional language tag of the literal; mutually exclusive with {@code
   *     datatype}; ignored when {@code iri} is {@code true}; when absent, the document's own {@code
   *     xml:lang} applies (feature 080)
   * @param iri when {@code true}, a non-blank value becomes the IRI resource of the triple's object
   *     instead of a literal (feature 080, mirroring feature 050); {@code false} by default.
   *     Appended at the END of the record, per the insertion-position rule
   */
  public record XPathMapping(
      String xpath, String predicate, String datatype, String language, boolean iri) {

    @ConstructorBinding
    public XPathMapping {}

    /** Kept so existing callers compile unchanged: a literal-only mapping (phase 1 behaviour). */
    public XPathMapping(String xpath, String predicate, String datatype, String language) {
      this(xpath, predicate, datatype, language, false);
    }
  }

  /**
   * The connection-pool settings of a {@code postgresql} data source (feature 071, ADR 0099), bound
   * from the YAML group {@code postgresql-pool}. Every setting is optional: a {@code null}
   * component takes the documented default of the adapter's module-local {@code
   * PostgresqlPoolOptions} (feature 063, ADR 0091; eviction settings feature 070, ADR 0098), so a
   * source that configures none of them pools exactly as before. The bootstrap maps the group to
   * that record in {@code ApplicationConfig}; an invalid value (a max size below 1, a non-positive
   * time-out) fails the boot at that mapping, like an invalid layout rule.
   *
   * @param maxSize the maximum number of physical connections, idle plus borrowed; defaults to 10
   * @param borrowTimeout how long a borrow waits for a free connection when the pool is exhausted
   *     before failing; defaults to 30 seconds
   * @param validationTimeout the time-out of the validation check on borrow; defaults to 5 seconds
   * @param idleTimeout how long a returned connection may sit idle before it is physically closed
   *     (feature 070, ADR 0098); defaults to 10 minutes
   * @param maxLifetime the maximum time a physical connection may live (feature 070, ADR 0098);
   *     defaults to 30 minutes
   */
  public record PostgresqlPoolProperties(
      Integer maxSize,
      Duration borrowTimeout,
      Duration validationTimeout,
      Duration idleTimeout,
      Duration maxLifetime) {}

  /**
   * The connection-pool settings of a {@code trino} data source (feature 071, ADR 0099), bound from
   * the YAML group {@code trino-pool}. Every setting is optional: a {@code null} component takes
   * the documented default of the adapter's module-local {@code TrinoPoolConfig} (feature 064, ADR
   * 0092; eviction settings feature 070, ADR 0098), so a source that configures none of them pools
   * exactly as before. The bootstrap maps the group to that record in {@code ApplicationConfig}; an
   * invalid value (a pool size below 1, a non-positive time-out) fails the boot at that mapping,
   * like an invalid layout rule. Validation on borrow (testOnBorrow) is off by default and was
   * added in feature 082 (ADR 0110), with a 5-second validation time-out.
   *
   * @param maximumPoolSize the maximum number of physical connections, idle plus borrowed; defaults
   *     to 4
   * @param borrowTimeout how long a borrow waits for a free connection when the pool is exhausted
   *     before failing; defaults to 30 seconds
   * @param idleTimeout how long a returned connection may sit idle before it is physically closed
   *     (feature 070, ADR 0098); defaults to 10 minutes
   * @param maxLifetime the maximum time a physical connection may live (feature 070, ADR 0098);
   *     defaults to 30 minutes
   * @param testOnBorrow whether an idle connection must answer a validation query before it is
   *     handed out (feature 082, ADR 0110); {@code false} by default
   * @param validationTimeout the time-out of that validation query (feature 082, ADR 0110);
   *     defaults to 5 seconds
   */
  public record TrinoPoolProperties(
      Integer maximumPoolSize,
      Duration borrowTimeout,
      Duration idleTimeout,
      Duration maxLifetime,
      Boolean testOnBorrow,
      Duration validationTimeout) {

    @ConstructorBinding
    public TrinoPoolProperties {}

    /** Kept so existing callers compile unchanged: validation on borrow off (feature 082). */
    public TrinoPoolProperties(
        Integer maximumPoolSize,
        Duration borrowTimeout,
        Duration idleTimeout,
        Duration maxLifetime) {
      this(maximumPoolSize, borrowTimeout, idleTimeout, maxLifetime, null, null);
    }
  }
}
