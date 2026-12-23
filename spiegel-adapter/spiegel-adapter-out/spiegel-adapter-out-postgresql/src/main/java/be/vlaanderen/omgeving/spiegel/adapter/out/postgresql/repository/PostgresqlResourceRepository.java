package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.PostgresqlMapping;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import be.vlaanderen.omgeving.spiegel.model.Profile;
import be.vlaanderen.omgeving.spiegel.model.SpResource;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import be.vlaanderen.omgeving.spiegel.model.exception.SourceException;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.URISyntaxException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.rdf.api.Graph;
import org.apache.commons.rdf.api.IRI;
import org.apache.commons.rdf.api.Literal;
import org.apache.commons.rdf.api.RDF;
import org.apache.commons.rdf.simple.SimpleRDF;

/**
 * ResourceRepository that publishes a read-only PostgreSQL table as Linked Data through a
 * declarative column-to-predicate mapping (feature 046, FR-DS-02, phase 1).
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
 * <p>Every non-null, non-empty value of a mapped column becomes a triple with the configured
 * predicate: a literal, optionally typed with a datatype or tagged with a language, or — when the
 * mapping's {@code iri} flag is set (feature 050, FR-DS-02, phase 2) — an IRI resource whose IRI is
 * the column value as-is. Several rows that match the same id merge their triples into one
 * description. Values are read as strings ({@link ResultSet#getString(int)}); a typed literal
 * therefore relies on the database's textual representation of the column.
 *
 * <p>The repository is single-table and read-only. Since feature 063 (ADR 0091) its connections
 * come from a {@link PostgresqlConnectionPool} — the pooling ADR 0073 postponed to a later phase —
 * instead of a fresh {@code DriverManager} connection per query: every query borrows a logical
 * connection and returns it with {@code close()}, so sequential queries reuse one physical
 * connection. The mapping is validated at construction — a missing table or subject-template, an
 * invalid identifier, or a table or column the database does not have fails fast as a {@link
 * SourceException}, so a misconfigured source stops the boot instead of failing per request. Table
 * and column names are inlined into the SQL unquoted after validation against an identifier pattern
 * (trusted configuration, no injection); they are folded by the database's own rules, so lowercase
 * names are portable between PostgreSQL and H2 in PostgreSQL compatibility mode.
 */
public class PostgresqlResourceRepository implements ResourceRepository, AutoCloseable {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");
  private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  private final PostgresqlConnectionPool pool;
  private final List<PostgresqlColumnMapping> columns;
  private final List<String> literals;
  private final List<String> idColumns;
  private final String selectSql;
  private final List<Integer> valueIndexes;
  private final RDF rdf = new SimpleRDF();

  /**
   * Validates the mapping against the database and prepares the lookup query, with the documented
   * default pool options (feature 063, ADR 0091) and without metrics. Its signature is unchanged
   * since feature 046; since feature 071 (ADR 0099) the bootstrap wires the six-argument
   * constructor below, which also carries the configured pool options and the meter registry.
   *
   * @param jdbcUrl the JDBC URL of the data source, e.g. {@code
   *     jdbc:postgresql://db.example.org:5432/mydb}
   * @param mapping the table mapping: table, subject-template and column-to-predicate mappings
   * @param credentialKey the key of the {@code username:password} secret in the platform's secret
   *     store; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @throws SourceException when the mapping is incomplete or invalid, or when the database cannot
   *     be reached or does not have the mapped table or columns
   */
  public PostgresqlResourceRepository(
      String jdbcUrl, PostgresqlMapping mapping, String credentialKey, SecretStore secretStore) {
    this(jdbcUrl, mapping, credentialKey, secretStore, PostgresqlPoolOptions.defaults());
  }

  /**
   * Validates the mapping against the database and prepares the lookup query, with explicit pool
   * options (feature 063, ADR 0091) and without metrics. The pool options are module-local: the
   * bootstrap cannot yet supply them from {@code application.yml}, so it uses the defaulting
   * constructor above.
   *
   * @param jdbcUrl the JDBC URL of the data source, e.g. {@code
   *     jdbc:postgresql://db.example.org:5432/mydb}
   * @param mapping the table mapping: table, subject-template and column-to-predicate mappings
   * @param credentialKey the key of the {@code username:password} secret in the platform's secret
   *     store; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param poolOptions the pool size and time-outs of the connection pool
   * @throws SourceException when the mapping is incomplete or invalid, or when the database cannot
   *     be reached or does not have the mapped table or columns
   */
  public PostgresqlResourceRepository(
      String jdbcUrl,
      PostgresqlMapping mapping,
      String credentialKey,
      SecretStore secretStore,
      PostgresqlPoolOptions poolOptions) {
    this(jdbcUrl, mapping, credentialKey, secretStore, poolOptions, null);
  }

  /**
   * Validates the mapping against the database and prepares the lookup query, with explicit pool
   * options (feature 063, ADR 0091) and a meter registry for the pool metrics (feature 071, ADR
   * 0099); {@code null} meters nothing and the repository behaves exactly as without one. This is
   * the constructor the bootstrap wires since feature 071.
   *
   * @param jdbcUrl the JDBC URL of the data source, e.g. {@code
   *     jdbc:postgresql://db.example.org:5432/mydb}
   * @param mapping the table mapping: table, subject-template and column-to-predicate mappings
   * @param credentialKey the key of the {@code username:password} secret in the platform's secret
   *     store; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param poolOptions the pool size and time-outs of the connection pool
   * @param meterRegistry the meter registry for the pool metrics; may be {@code null}
   * @throws SourceException when the mapping is incomplete or invalid, or when the database cannot
   *     be reached or does not have the mapped table or columns
   */
  public PostgresqlResourceRepository(
      String jdbcUrl,
      PostgresqlMapping mapping,
      String credentialKey,
      SecretStore secretStore,
      PostgresqlPoolOptions poolOptions,
      MeterRegistry meterRegistry) {
    if (jdbcUrl == null || jdbcUrl.isBlank()) {
      throw new SourceException("The postgresql data source has no JDBC url.", null);
    }
    if (mapping == null) {
      throw new SourceException("The postgresql data source has no mapping.", null);
    }
    this.columns = List.copyOf(mapping.columns());
    checkMappingIris(this.columns);

    String table = mapping.table();
    if (table == null || table.isBlank()) {
      throw new SourceException("The postgresql mapping has no table.", null);
    }
    validateTableName(table);

    String template = mapping.subjectTemplate();
    if (template == null || template.isBlank()) {
      throw new SourceException("The postgresql data source has no subject-template.", null);
    }
    this.literals = new ArrayList<>();
    this.idColumns = new ArrayList<>();
    parseTemplate(template, literals, idColumns);

    // The SELECT list: the id columns plus every mapped column, each once, in order.
    LinkedHashSet<String> selectColumns = new LinkedHashSet<>(idColumns);
    for (PostgresqlColumnMapping column : columns) {
      String name = column.column();
      if (name == null || !IDENTIFIER.matcher(name).matches()) {
        throw new SourceException(
            "A postgresql column mapping has no valid column name: " + name, null);
      }
      selectColumns.add(name);
    }
    List<String> selectList = List.copyOf(selectColumns);
    this.valueIndexes = new ArrayList<>();
    for (PostgresqlColumnMapping column : columns) {
      valueIndexes.add(selectList.indexOf(column.column()) + 1);
    }

    String selectCsv = String.join(", ", selectList);
    StringBuilder where = new StringBuilder();
    for (String idColumn : idColumns) {
      if (where.length() > 0) {
        where.append(" AND ");
      }
      where.append(idColumn).append(" = ?");
    }
    this.selectSql = "SELECT " + selectCsv + " FROM " + table + " WHERE " + where;

    // The pool is created only once the mapping itself is valid, so a mapping error leaks no
    // connections.
    this.pool =
        new PostgresqlConnectionPool(
            jdbcUrl, credentialKey, secretStore, poolOptions, meterRegistry);

    // Fail fast: a probe query proves the table and every referenced column exist. The probe
    // borrows from the pool and returns the connection, which the first query then reuses.
    String probeSql = "SELECT " + selectCsv + " FROM " + table + " WHERE 1 = 0";
    try (Connection connection = pool.borrow();
        Statement statement = connection.createStatement();
        ResultSet probe = statement.executeQuery(probeSql)) {
      // Executing the probe is the check; an empty result is expected.
    } catch (SQLException exception) {
      pool.close();
      throw new SourceException(
          "The postgresql data source cannot be reached, or the mapping refers to an unknown table"
              + " or column.",
          exception);
    }
  }

  /**
   * The connection pool behind this repository; visible for testing and for a future operational
   * wiring (ADR 0091).
   */
  PostgresqlConnectionPool pool() {
    return pool;
  }

  /** Closes the connection pool: every idle physical connection is physically closed. */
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

  /** Validates a table name, optionally schema-qualified ({@code schema.table}). */
  private static void validateTableName(String table) {
    for (String part : table.split("\\.")) {
      if (!IDENTIFIER.matcher(part).matches()) {
        throw new SourceException(
            "The postgresql mapping has an invalid table name: " + table, null);
      }
    }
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
    try (Connection connection = pool.borrow();
        PreparedStatement statement = connection.prepareStatement(selectSql)) {
      for (int i = 0; i < values.size(); i++) {
        statement.setString(i + 1, values.get(i));
      }
      try (ResultSet result = statement.executeQuery()) {
        Graph graph = rdf.createGraph();
        IRI subject = rdf.createIRI(uri);
        while (result.next()) {
          for (int i = 0; i < columns.size(); i++) {
            PostgresqlColumnMapping mapping = columns.get(i);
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
      throw new SourceException(
          "The postgresql data source failed to answer the query.", exception);
    }
  }

  /** The column value as a literal: language-tagged, typed, or a plain string literal. */
  private Literal literal(String value, PostgresqlColumnMapping mapping) {
    if (mapping.language() != null && !mapping.language().isBlank()) {
      return rdf.createLiteral(value, mapping.language());
    }
    if (mapping.datatype() != null && !mapping.datatype().isBlank()) {
      return rdf.createLiteral(value, rdf.createIRI(mapping.datatype()));
    }
    return rdf.createLiteral(value);
  }

  /**
   * Fails fast on a predicate or datatype IRI in the mapping configuration that is not a valid
   * absolute IRI (feature 050): a typo stops the boot instead of failing every request later.
   */
  private static void checkMappingIris(List<PostgresqlColumnMapping> columns) {
    for (PostgresqlColumnMapping mapping : columns) {
      checkIri(mapping.predicate(), "A postgresql column mapping predicate");
      checkIri(mapping.datatype(), "A postgresql column mapping datatype");
    }
  }

  private static void checkIri(String value, String what) {
    if (value == null || value.isBlank()) {
      return;
    }
    URI uri;
    try {
      uri = new URI(value);
    } catch (URISyntaxException e) {
      throw new SourceException(what + " '" + value + "' is not a valid IRI.", e);
    }
    if (!uri.isAbsolute()) {
      throw new SourceException(what + " '" + value + "' is not an absolute IRI.", null);
    }
  }
}
