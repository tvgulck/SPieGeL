package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.trino.TrinoMapping;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;

/**
 * ResourceRepository that publishes a read-only Trino table as Linked Data through a declarative
 * column-to-predicate mapping (feature 049, FR-DS-02, phase 1), mirroring the PostgreSQL adapter of
 * feature 046.
 *
 * <p>The {@code subject-template} (e.g. {@code https://example.org/id/{code}}) renders the subject
 * IRI of every row: each {@code {column}} placeholder is replaced by the row's column value. The
 * placeholders double as the id columns of the lookup: a request whose resource IRI matches the
 * template is answered with one plain JDBC query, {@code SELECT <columns> FROM <table> WHERE <id
 * column> = ?} (one {@code = ?} per placeholder, combined with {@code AND}); the placeholder values
 * are extracted by matching the requested IRI against the template's literal parts. An IRI that
 * does not match the template, or a query without rows, answers {@link Optional#empty()}, which the
 * web layer turns into the usual 404.
 *
 * <p>Every non-null, non-empty value of a mapped column becomes a literal triple with the
 * configured predicate, optionally typed with a datatype or tagged with a language. Several rows
 * that match the same id merge their triples into one description. Values are read as strings
 * ({@link ResultSet#getString(int)}); a typed literal therefore relies on the database's textual
 * representation of the column.
 *
 * <p>The mapping is single-table and read-only. Since feature 064 (ADR 0092) the queries borrow
 * their connections from a {@link TrinoConnectionPool} — the pooling ADR 0076 postponed — instead
 * of opening a fresh {@code DriverManager} connection per query; closing a borrowed connection
 * returns it to the pool, so the try-with-resources shape is unchanged. The pool settings are
 * module-local with the {@link TrinoPoolConfig#defaults() documented defaults}; the bootstrap wires
 * the four-argument constructor and therefore always runs with those defaults. The mapping is
 * validated at construction — a missing table or subject-template, an invalid identifier, or a
 * table or column the database does not have fails fast as a {@link SourceException}, so a
 * misconfigured source stops the boot instead of failing per request. Table and column names are
 * inlined into the SQL unquoted after validation against an identifier pattern (trusted
 * configuration, no injection); they are folded by the database's own rules. A Trino table name is
 * usually fully qualified ({@code catalog.schema.table}), which the identifier validation accepts
 * part by part.
 *
 * <p>Since feature 076 (ADR 0104) an id column may declare an explicit cast in the mapping ({@link
 * TrinoIdColumnCast}): a numeric id column is no longer string-comparable only. The declared SQL
 * type serves two purposes from one declaration — the lookup SQL compares the column to {@code
 * CAST(? AS <type>)} instead of a bare {@code ?}, and the placeholder value is bound with the
 * matching JDBC setter instead of {@code setString}, so a numeric id is no longer bound as varchar.
 * A placeholder value that cannot have the declared type matches no row and answers {@link
 * Optional#empty()} without querying, the same not-found as an IRI outside the template. The cast
 * types are validated at construction (an id column of the subject-template only, no duplicates, a
 * supported numeric type), and when at least one cast is declared the boot-time probe mirrors the
 * cast comparisons with {@code NULL} parameters, so an unknown type or a column the cast cannot be
 * compared with fails the boot instead of the first request. Without declared casts the generated
 * SQL and the binding are exactly those of feature 049. The parameter-side cast and the typed
 * binding were verified against a real Trino 484 during development: a bare {@code = ?} with {@code
 * setString} fails there ({@code Cannot apply operator: bigint = varchar}), the explicit cast
 * answers the lookup.
 *
 * <p>Since feature 097 (ADR 0125) an id column may also declare a temporal or uuid cast — {@code
 * date}, {@code time} or {@code uuid} — so a table keyed by such a column can be published too. The
 * declared type again serves two purposes from one declaration: the lookup SQL compares the column
 * to {@code CAST(? AS <type>)} (a bare {@code = ?} with {@code setString} fails on a real Trino 484
 * for these types as well, {@code Cannot apply operator: date = varchar}), and the placeholder
 * value is validated in Java before querying — a value outside the type's canonical shape answers
 * {@link Optional#empty()} without querying, the same not-found as an IRI outside the template. The
 * validated value is bound with {@code setString} and the explicit cast in the SQL performs the
 * conversion, because the typed JDBC setters were verified against a real Trino 484 to be unsafe
 * for these types: {@code setDate} and {@code setTimestamp} convert through the JVM's default
 * timezone and query the wrong value across a daylight-saving midnight gap or a skipped calendar
 * day, {@code setTime} drops fractional seconds, and the driver rejects {@code setObject} for
 * {@code java.util.UUID} and {@code java.time.LocalTime}. The numeric casts of feature 076 keep
 * their typed setters, and without a declared cast the generated SQL and the binding are exactly
 * those of feature 049. {@code timestamp} is deliberately not supported yet: Trino's cast accepts
 * only the space-separated form of a timestamp, a space is illegal in the resource IRI the lookup
 * matches against, and the ISO {@code T} form Trino rejects — ADR 0125 records the evidence and the
 * follow-up.
 *
 * <p>The lookup SQL is standard SQL, so the unit tests run against plain H2 in-memory. The Trino
 * dialect differences that phase 1 does not verify against a real Trino (only the opt-in
 * Testcontainers test does): the textual representation {@link ResultSet#getString(int)} returns
 * for Trino types such as {@code decimal}, {@code timestamp} and {@code varchar} (a typed literal
 * relies on it), the case folding of unquoted identifiers (Trino folds to lowercase), and the
 * behaviour of the boot-time probe query on Trino-specific connectors.
 */
public class TrinoResourceRepository implements ResourceRepository, AutoCloseable {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");
  private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  /**
   * The shape of a declared cast type (feature 076, ADR 0104): a single word with an optional
   * parenthesised list of numeric parameters, e.g. {@code bigint} or {@code decimal(10,2)}. The
   * type is inlined into the SQL only in its normalised form after this validation and the
   * supported-type check below (trusted configuration, no injection).
   */
  private static final Pattern SQL_TYPE =
      Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\([0-9]+(\\s*,\\s*[0-9]+)*\\))?");

  /**
   * The supported cast types (features 076 and 097, ADRs 0104 and 0125): the numeric SQL types of
   * feature 076, each with its typed JDBC binding, plus the temporal and uuid types of feature 097,
   * which are validated in Java and bound as a string under the explicit cast in the SQL. Other
   * types are a later phase — {@code timestamp} among them: Trino's cast accepts only the
   * space-separated form of a timestamp, a space is illegal in the resource IRI the lookup is
   * matched against, and the ISO {@code T} form Trino rejects (ADR 0125 records the evidence).
   */
  private static final List<String> CAST_TYPES =
      List.of(
          "tinyint",
          "smallint",
          "integer",
          "bigint",
          "real",
          "double",
          "decimal",
          "numeric",
          "date",
          "time",
          "uuid");

  /**
   * The canonical shape of a {@code date} id value (feature 097, ADR 0125): the zero-padded ISO
   * form with a four-digit year. Trino's own cast accepts more forms (unpadded fields, surrounding
   * whitespace, signed or wider years); the filter deliberately accepts only the canonical form, so
   * every value it accepts is also accepted by the database's cast, and the database remains the
   * final arbiter.
   */
  private static final Pattern DATE_VALUE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

  /**
   * The canonical shape of a {@code uuid} id value (feature 097, ADR 0125): the hyphenated
   * 8-4-4-4-12 hexadecimal form, in upper or lower case. {@link java.util.UUID#fromString(String)}
   * is deliberately not used: it accepts shortened forms such as {@code 1-1-1-1-1} that Trino's
   * cast rejects, which would surface as a query failure instead of a not-found.
   */
  private static final Pattern UUID_VALUE =
      Pattern.compile(
          "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

  /**
   * The canonical shape of a {@code time} id value (feature 097, ADR 0125): {@code HH:mm} with
   * optional seconds and up to nine fractional digits — the forms {@link LocalTime#parse} and
   * Trino's cast both accept.
   */
  private static final Pattern TIME_VALUE =
      Pattern.compile("\\d{2}:\\d{2}(:\\d{2}(\\.\\d{1,9})?)?");

  private final TrinoConnectionPool pool;
  private final List<TrinoColumnMapping> columns;
  private final List<String> literals;
  private final List<String> idColumns;
  private final Map<String, IdColumnCast> idColumnCasts;
  private final String selectSql;
  private final String probeSql;
  private final List<Integer> valueIndexes;
  private final RDF rdf = new SimpleRDF();

  /**
   * A validated id-column cast (feature 076, ADR 0104): the normalised SQL type inlined into the
   * generated SQL, and the base type that selects the JDBC binding of the placeholder value.
   */
  private record IdColumnCast(String sqlType, String baseType) {}

  /**
   * Validates the mapping against the database and prepares the lookup query, with the {@link
   * TrinoPoolConfig#defaults() documented default pool settings} and without metrics. Its signature
   * is unchanged since feature 049; since feature 071 (ADR 0099) the bootstrap wires the
   * six-argument constructor below, which also carries the configured pool settings and the meter
   * registry.
   *
   * @param jdbcUrl the JDBC URL of the data source, e.g. {@code
   *     jdbc:trino://trino.example.org:8080/mycatalog}
   * @param mapping the table mapping: table, subject-template and column-to-predicate mappings
   * @param credentialKey the key of the {@code username:password} secret in the platform's secret
   *     store; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @throws SourceException when the mapping is incomplete or invalid, or when the database cannot
   *     be reached or does not have the mapped table or columns
   */
  public TrinoResourceRepository(
      String jdbcUrl, TrinoMapping mapping, String credentialKey, SecretStore secretStore) {
    this(jdbcUrl, mapping, credentialKey, secretStore, TrinoPoolConfig.defaults());
  }

  /**
   * Validates the mapping against the database and prepares the lookup query, with the given
   * module-local pool settings (feature 064, ADR 0092) and without metrics.
   *
   * @param jdbcUrl the JDBC URL of the data source, e.g. {@code
   *     jdbc:trino://trino.example.org:8080/mycatalog}
   * @param mapping the table mapping: table, subject-template and column-to-predicate mappings
   * @param credentialKey the key of the {@code username:password} secret in the platform's secret
   *     store; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param poolConfig the connection-pool settings
   * @throws SourceException when the mapping is incomplete or invalid, or when the database cannot
   *     be reached or does not have the mapped table or columns
   */
  public TrinoResourceRepository(
      String jdbcUrl,
      TrinoMapping mapping,
      String credentialKey,
      SecretStore secretStore,
      TrinoPoolConfig poolConfig) {
    this(jdbcUrl, mapping, credentialKey, secretStore, poolConfig, null);
  }

  /**
   * Validates the mapping against the database and prepares the lookup query, with the given
   * module-local pool settings (feature 064, ADR 0092) and a meter registry for the pool metrics
   * (feature 071, ADR 0099); {@code null} meters nothing and the repository behaves exactly as
   * without one. This is the constructor the bootstrap wires since feature 071.
   *
   * @param jdbcUrl the JDBC URL of the data source, e.g. {@code
   *     jdbc:trino://trino.example.org:8080/mycatalog}
   * @param mapping the table mapping: table, subject-template and column-to-predicate mappings
   * @param credentialKey the key of the {@code username:password} secret in the platform's secret
   *     store; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param poolConfig the connection-pool settings
   * @param meterRegistry the meter registry for the pool metrics; may be {@code null}
   * @throws SourceException when the mapping is incomplete or invalid, or when the database cannot
   *     be reached or does not have the mapped table or columns
   */
  public TrinoResourceRepository(
      String jdbcUrl,
      TrinoMapping mapping,
      String credentialKey,
      SecretStore secretStore,
      TrinoPoolConfig poolConfig,
      MeterRegistry meterRegistry) {
    if (jdbcUrl == null || jdbcUrl.isBlank()) {
      throw new SourceException("The trino data source has no JDBC url.", null);
    }
    if (mapping == null) {
      throw new SourceException("The trino data source has no mapping.", null);
    }
    this.columns = List.copyOf(mapping.columns());

    String table = mapping.table();
    if (table == null || table.isBlank()) {
      throw new SourceException("The trino mapping has no table.", null);
    }
    validateTableName(table);

    String template = mapping.subjectTemplate();
    if (template == null || template.isBlank()) {
      throw new SourceException("The trino data source has no subject-template.", null);
    }
    this.literals = new ArrayList<>();
    this.idColumns = new ArrayList<>();
    parseTemplate(template, literals, idColumns);
    this.idColumnCasts = validateCasts(mapping.idColumnCasts(), idColumns);

    // The SELECT list: the id columns plus every mapped column, each once, in order.
    LinkedHashSet<String> selectColumns = new LinkedHashSet<>(idColumns);
    for (TrinoColumnMapping column : columns) {
      String name = column.column();
      if (name == null || !IDENTIFIER.matcher(name).matches()) {
        throw new SourceException("A trino column mapping has no valid column name: " + name, null);
      }
      selectColumns.add(name);
    }
    List<String> selectList = List.copyOf(selectColumns);
    this.valueIndexes = new ArrayList<>();
    for (TrinoColumnMapping column : columns) {
      valueIndexes.add(selectList.indexOf(column.column()) + 1);
    }

    String selectCsv = String.join(", ", selectList);
    StringBuilder where = new StringBuilder();
    for (String idColumn : idColumns) {
      if (where.length() > 0) {
        where.append(" AND ");
      }
      where.append(idColumn).append(" = ").append(lookupParameter(idColumn));
    }
    this.selectSql = "SELECT " + selectCsv + " FROM " + table + " WHERE " + where;

    // Fail fast: a probe query proves the table and every referenced column exist. The pool is
    // created lazily, so the probe also opens the first physical connection: an unreachable
    // database or wrong credentials fail here, at boot.
    this.pool =
        new TrinoConnectionPool(jdbcUrl, credentialKey, secretStore, poolConfig, meterRegistry);
    this.probeSql = probeSql(selectCsv, table);
    try (Connection connection = pool.getConnection();
        Statement statement = connection.createStatement();
        ResultSet probe = statement.executeQuery(probeSql)) {
      // Executing the probe is the check; an empty result is expected.
    } catch (SQLException exception) {
      pool.close(); // the repository is never returned; do not leak the pool's connections
      throw new SourceException(
          "The trino data source cannot be reached, or the mapping refers to an unknown table"
              + " or column.",
          exception);
    }
  }

  /** Closes the connection pool; the bootstrap's bean destruction calls this automatically. */
  @Override
  public void close() {
    pool.close();
  }

  /**
   * Splits the template into its literal parts and placeholder column names. Fails fast on a
   * template without placeholders, on adjacent placeholders (their values could not be told apart),
   * and on a placeholder that is not a valid column name.
   */
  private static void parseTemplate(
      String template, List<String> literals, List<String> idColumns) {
    Matcher matcher = PLACEHOLDER.matcher(template);
    int position = 0;
    while (matcher.find()) {
      literals.add(template.substring(position, matcher.start()));
      String name = matcher.group(1);
      if (!IDENTIFIER.matcher(name).matches()) {
        throw new SourceException(
            "The subject-template placeholder {" + name + "} is not a valid column name.", null);
      }
      idColumns.add(name);
      position = matcher.end();
    }
    literals.add(template.substring(position));
    if (idColumns.isEmpty()) {
      throw new SourceException("The subject-template has no {column} placeholder.", null);
    }
    for (int i = 1; i < literals.size() - 1; i++) {
      if (literals.get(i).isEmpty()) {
        throw new SourceException(
            "The subject-template has adjacent placeholders; separate them with literal text.",
            null);
      }
    }
  }

  /**
   * Validates a table name, optionally qualified ({@code catalog.schema.table} for Trino, {@code
   * schema.table} or a bare table name).
   */
  private static void validateTableName(String table) {
    for (String part : table.split("\\.")) {
      if (!IDENTIFIER.matcher(part).matches()) {
        throw new SourceException("The trino mapping has an invalid table name: " + table, null);
      }
    }
  }

  /**
   * Validates the declared id-column casts (feature 076, ADR 0104) and indexes them by id column.
   * Fails fast on a cast for a column that is not an id column of the subject-template, on a
   * duplicate cast, and on an invalid or unsupported SQL type.
   */
  private static Map<String, IdColumnCast> validateCasts(
      List<TrinoIdColumnCast> casts, List<String> idColumns) {
    Map<String, IdColumnCast> validated = new LinkedHashMap<>();
    for (TrinoIdColumnCast cast : casts) {
      String column = cast.column();
      if (column == null || !IDENTIFIER.matcher(column).matches()) {
        throw new SourceException(
            "A trino id-column cast has no valid column name: " + column, null);
      }
      if (!idColumns.contains(column)) {
        throw new SourceException(
            "The trino mapping declares a cast for column "
                + column
                + " which is not an id column of the subject-template.",
            null);
      }
      if (validated.containsKey(column)) {
        throw new SourceException(
            "The trino mapping declares several casts for id column " + column + ".", null);
      }
      validated.put(column, validatedType(column, cast.type()));
    }
    return validated;
  }

  /**
   * Validates one declared cast type and returns it normalised (lowercase, no whitespace), so the
   * SQL inlines only a type built from validated parts. The type must match the {@link #SQL_TYPE}
   * shape, name a supported type, and carry parameters only when the type takes them.
   */
  private static IdColumnCast validatedType(String column, String type) {
    if (type == null || type.isBlank()) {
      throw new SourceException(
          "The trino id-column cast for " + column + " has no SQL type.", null);
    }
    if (!SQL_TYPE.matcher(type).matches()) {
      throw new SourceException(
          "The trino id-column cast for "
              + column
              + " has an invalid SQL type: "
              + type
              + "; expected a single word with optional numeric parameters, e.g. bigint or"
              + " decimal(10,2).",
          null);
    }
    String normalised = type.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    int parenthesis = normalised.indexOf('(');
    String baseType = parenthesis < 0 ? normalised : normalised.substring(0, parenthesis);
    if (!CAST_TYPES.contains(baseType)) {
      throw new SourceException(
          "The trino id-column cast for "
              + column
              + " has an unsupported SQL type: "
              + type
              + "; supported types are "
              + String.join(", ", CAST_TYPES)
              + ".",
          null);
    }
    if (parenthesis >= 0 && !baseType.equals("decimal") && !baseType.equals("numeric")) {
      throw new SourceException(
          "The trino id-column cast for "
              + column
              + " declares parameters on a type that takes none: "
              + type
              + ".",
          null);
    }
    return new IdColumnCast(normalised, baseType);
  }

  /**
   * The right-hand side of one id-column comparison in the lookup SQL: a bare {@code ?} as in
   * feature 049, or {@code CAST(? AS <type>)} when the id column declares a cast (feature 076, ADR
   * 0104).
   */
  private String lookupParameter(String idColumn) {
    IdColumnCast cast = idColumnCasts.get(idColumn);
    return cast == null ? "?" : "CAST(? AS " + cast.sqlType() + ")";
  }

  /**
   * The boot-time probe SQL. Without declared casts it is exactly the probe of feature 049. With
   * declared casts it also mirrors each cast comparison with a {@code NULL} parameter, so an
   * unknown type or a column the cast cannot be compared with fails the boot instead of the first
   * request (feature 076, ADR 0104).
   */
  private String probeSql(String selectCsv, String table) {
    if (idColumnCasts.isEmpty()) {
      return "SELECT " + selectCsv + " FROM " + table + " WHERE 1 = 0";
    }
    StringBuilder where = new StringBuilder();
    for (String idColumn : idColumns) {
      IdColumnCast cast = idColumnCasts.get(idColumn);
      if (cast == null) {
        continue;
      }
      if (where.length() > 0) {
        where.append(" AND ");
      }
      where.append(idColumn).append(" = CAST(NULL AS ").append(cast.sqlType()).append(")");
    }
    return "SELECT " + selectCsv + " FROM " + table + " WHERE " + where + " AND 1 = 0";
  }

  /**
   * The generated lookup SQL; package-private so the module's tests can pin the generated cast
   * (feature 076, ADR 0104).
   */
  String selectSql() {
    return selectSql;
  }

  /**
   * The generated boot-time probe SQL; package-private so the module's tests can pin it (feature
   * 076, ADR 0104).
   */
  String probeSql() {
    return probeSql;
  }

  /**
   * Matches a resource IRI against the subject-template and returns the placeholder values in
   * order, or {@code null} when the IRI does not match. Each placeholder value runs up to the next
   * literal part; the first match wins, so a template whose literal parts repeat is ambiguous by
   * configuration.
   */
  private List<String> match(String uri) {
    int count = idColumns.size();
    String first = literals.get(0);
    if (!uri.startsWith(first)) {
      return null;
    }
    int position = first.length();
    List<String> values = new ArrayList<>();
    for (int i = 0; i < count - 1; i++) {
      String literal = literals.get(i + 1);
      int index = uri.indexOf(literal, position);
      if (index < 0) {
        return null;
      }
      values.add(uri.substring(position, index));
      position = index + literal.length();
    }
    String last = literals.get(count);
    if (!uri.endsWith(last)) {
      return null;
    }
    int end = uri.length() - last.length();
    if (end < position) {
      return null;
    }
    values.add(uri.substring(position, end));
    return values;
  }

  @Override
  public Optional<Graph> findByResource(
      UserContext userContext, SpResource spResource, Profile profile) {
    // Same resource IRI as the SPARQL endpoint adapter builds (feature 001).
    String uri = spResource.namespace() + spResource.pad() + "/" + spResource.localid();
    List<String> values = match(uri);
    if (values == null) {
      return Optional.empty();
    }
    // Features 076 and 097 (ADRs 0104 and 0125): a placeholder value that cannot have the declared
    // cast type matches no row, so the id is not found without querying — the same not-found as an
    // IRI outside the template. Without a declared cast the value stays the string of feature 049.
    Object[] parameters = new Object[values.size()];
    for (int i = 0; i < values.size(); i++) {
      IdColumnCast cast = idColumnCasts.get(idColumns.get(i));
      parameters[i] = cast == null ? values.get(i) : parse(values.get(i), cast.baseType());
      if (parameters[i] == null) {
        return Optional.empty();
      }
    }
    try (Connection connection = pool.getConnection();
        PreparedStatement statement = connection.prepareStatement(selectSql)) {
      for (int i = 0; i < parameters.length; i++) {
        bind(statement, i + 1, parameters[i]);
      }
      try (ResultSet result = statement.executeQuery()) {
        Graph graph = rdf.createGraph();
        IRI subject = rdf.createIRI(uri);
        while (result.next()) {
          for (int i = 0; i < columns.size(); i++) {
            TrinoColumnMapping mapping = columns.get(i);
            if (mapping.predicate() == null) {
              continue;
            }
            String value = result.getString(valueIndexes.get(i));
            if (mapping.iri()) {
              // Feature 050: the column value is an absolute IRI as-is; a blank value yields no
              // triple.
              if (value == null || value.isBlank()) {
                continue;
              }
              graph.add(subject, rdf.createIRI(mapping.predicate()), rdf.createIRI(value));
            } else {
              if (value == null || value.isEmpty()) {
                continue;
              }
              graph.add(subject, rdf.createIRI(mapping.predicate()), literal(value, mapping));
            }
          }
        }
        return graph.size() > 0 ? Optional.of(graph) : Optional.empty();
      }
    } catch (SQLException exception) {
      throw new SourceException("The trino data source failed to answer the query.", exception);
    }
  }

  /** The column value as a literal: language-tagged, typed, or a plain string literal. */
  private Literal literal(String value, TrinoColumnMapping mapping) {
    if (mapping.language() != null && !mapping.language().isBlank()) {
      return rdf.createLiteral(value, mapping.language());
    }
    if (mapping.datatype() != null && !mapping.datatype().isBlank()) {
      return rdf.createLiteral(value, rdf.createIRI(mapping.datatype()));
    }
    return rdf.createLiteral(value);
  }

  /**
   * Parses a placeholder value to the Java type of the declared cast (features 076 and 097, ADRs
   * 0104 and 0125), or answers {@code null} when the value cannot have that type — the caller then
   * answers not found without querying. The database's own cast remains the final arbiter; this
   * parse is the first-line filter that keeps a malformed id a 404 instead of a query failure. The
   * numeric types answer their typed value for the matching JDBC setter; the temporal and uuid
   * types answer the validated value itself, so the existing binding sends it with {@code
   * setString} and the explicit cast in the SQL performs the conversion (see the class
   * documentation for the evidence against the typed setters).
   */
  private static Object parse(String value, String baseType) {
    try {
      return switch (baseType) {
        case "tinyint" -> Byte.valueOf(value);
        case "smallint" -> Short.valueOf(value);
        case "integer" -> Integer.valueOf(value);
        case "bigint" -> Long.valueOf(value);
        case "real" -> finiteFloat(value);
        case "double" -> finiteDouble(value);
        case "decimal", "numeric" -> new BigDecimal(value);
        case "date" -> dateValue(value);
        case "time" -> timeValue(value);
        case "uuid" -> uuidValue(value);
        default ->
            throw new IllegalStateException("No binding for the declared cast type: " + baseType);
      };
    } catch (NumberFormatException exception) {
      return null;
    }
  }

  /** Parses a {@code real} value; a non-finite value (NaN, Infinity) has no row to match. */
  private static Float finiteFloat(String value) {
    float parsed = Float.parseFloat(value);
    return Float.isFinite(parsed) ? parsed : null;
  }

  /** Parses a {@code double} value; a non-finite value (NaN, Infinity) has no row to match. */
  private static Double finiteDouble(String value) {
    double parsed = Double.parseDouble(value);
    return Double.isFinite(parsed) ? parsed : null;
  }

  /**
   * Validates a {@code date} placeholder value (feature 097, ADR 0125) and answers it unchanged, or
   * {@code null} when it is not the canonical zero-padded ISO form of a real calendar date — the
   * caller then answers not found without querying.
   */
  private static String dateValue(String value) {
    if (!DATE_VALUE.matcher(value).matches()) {
      return null;
    }
    try {
      LocalDate.parse(value);
      return value;
    } catch (DateTimeParseException exception) {
      return null;
    }
  }

  /**
   * Validates a {@code time} placeholder value (feature 097, ADR 0125) and answers it unchanged, or
   * {@code null} when it is not a valid time of day; see {@link #dateValue(String)}.
   */
  private static String timeValue(String value) {
    if (!TIME_VALUE.matcher(value).matches()) {
      return null;
    }
    try {
      LocalTime.parse(value);
      return value;
    } catch (DateTimeParseException exception) {
      return null;
    }
  }

  /**
   * Validates a {@code uuid} placeholder value (feature 097, ADR 0125) against the canonical
   * hyphenated hexadecimal shape and answers it unchanged, or {@code null}; see {@link
   * #dateValue(String)}.
   */
  private static String uuidValue(String value) {
    return UUID_VALUE.matcher(value).matches() ? value : null;
  }

  /**
   * Binds one lookup parameter (features 076 and 097, ADRs 0104 and 0125): the typed value of a
   * declared numeric cast with the matching JDBC setter, the validated string of a declared
   * temporal or uuid cast with {@code setString} under the explicit cast in the SQL, or the string
   * with {@code setString} exactly as in feature 049 when no cast is declared.
   */
  private static void bind(PreparedStatement statement, int index, Object value)
      throws SQLException {
    if (value instanceof Long longValue) {
      statement.setLong(index, longValue);
    } else if (value instanceof Integer integerValue) {
      statement.setInt(index, integerValue);
    } else if (value instanceof Short shortValue) {
      statement.setShort(index, shortValue);
    } else if (value instanceof Byte byteValue) {
      statement.setByte(index, byteValue);
    } else if (value instanceof Float floatValue) {
      statement.setFloat(index, floatValue);
    } else if (value instanceof Double doubleValue) {
      statement.setDouble(index, doubleValue);
    } else if (value instanceof BigDecimal decimalValue) {
      statement.setBigDecimal(index, decimalValue);
    } else {
      statement.setString(index, (String) value);
    }
  }
}
