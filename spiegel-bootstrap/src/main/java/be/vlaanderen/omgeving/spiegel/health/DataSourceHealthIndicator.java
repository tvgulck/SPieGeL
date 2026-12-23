package be.vlaanderen.omgeving.spiegel.health;

import be.vlaanderen.omgeving.spiegel.adapter.out.csv.CsvTable;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonReaderSettings;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonTable;
import be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository.PostgresqlConnections;
import be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository.TrinoConnections;
import be.vlaanderen.omgeving.spiegel.adapter.out.xml.XmlTable;
import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.sparql.exec.http.QueryExecutionHTTPBuilder;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * A health indicator that really checks the configured data sources (NFR-OPS-04): for every data
 * source of kind {@code sparql} it sends an {@code ASK} query with a short time-out and reports the
 * source by name in the details; for kind {@code csv} (feature 043, FR-DS-02) it reads the CSV
 * file, like the repository does at boot; for kind {@code json} (feature 045, FR-DS-02) it reads
 * the JSON file and resolves its rows pointer the same way; for kind {@code postgresql} (feature
 * 046, FR-DS-02) it opens a JDBC connection and runs {@code SELECT 1}; for kind {@code trino}
 * (feature 049, FR-DS-02) it does the same over the Trino JDBC driver; for kind {@code xml}
 * (feature 057, FR-DS-02) it loads the XML document and resolves its rows XPath the same way. The
 * overall status is {@code UP} when every source answers and {@code DOWN} otherwise, so the
 * platform's probes see a failing store.
 */
public class DataSourceHealthIndicator implements HealthIndicator {

  /** The time-out of a health check, capped so a hanging store never blocks the probe long. */
  private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(5);

  private final Map<String, DataSourceProperties> dataSources;
  private final HttpClient httpClient;
  private final SecretStore secretStore;

  public DataSourceHealthIndicator(SpiegelProperties properties) {
    this(properties, key -> java.util.Optional.empty());
  }

  public DataSourceHealthIndicator(SpiegelProperties properties, SecretStore secretStore) {
    this(properties, secretStore, HttpClient.newBuilder().connectTimeout(HEALTH_TIMEOUT).build());
  }

  DataSourceHealthIndicator(SpiegelProperties properties, HttpClient httpClient) {
    this(properties, key -> java.util.Optional.empty(), httpClient);
  }

  DataSourceHealthIndicator(
      SpiegelProperties properties, SecretStore secretStore, HttpClient httpClient) {
    this.dataSources = properties.dataSources();
    this.secretStore = secretStore;
    this.httpClient = httpClient;
  }

  @Override
  public Health health() {
    Map<String, Object> details = new LinkedHashMap<>();
    boolean up = true;
    for (Map.Entry<String, DataSourceProperties> entry : dataSources.entrySet()) {
      String name = entry.getKey();
      DataSourceProperties dataSource = entry.getValue();
      if ("csv".equals(dataSource.kind())) {
        try {
          // The probe reads with the same in-memory row threshold the repository uses (feature
          // 071, ADR 0099), so a large file is parsed without being retained here either.
          CsvTable.load(
              dataSource.url(),
              dataSource.csvMaxInMemoryRows() != null
                  ? dataSource.csvMaxInMemoryRows()
                  : CsvTable.DEFAULT_MAX_IN_MEMORY_ROWS);
          details.put(name, "UP");
        } catch (Exception exception) {
          up = false;
          // The store's raw message stays out of the health response (FR-4, AC-4.2).
          details.put(name, "DOWN");
        }
        continue;
      }
      if ("json".equals(dataSource.kind())) {
        try {
          String rowsPointer =
              dataSource.jsonMapping() != null ? dataSource.jsonMapping().rowsPointer() : null;
          // The probe reads with the same stream threshold the repository uses (feature 071, ADR
          // 0099); without a configured threshold the settings resolve as before.
          JsonReaderSettings settings =
              dataSource.jsonStreamThresholdBytes() != null
                  ? new JsonReaderSettings(dataSource.jsonStreamThresholdBytes())
                  : JsonReaderSettings.resolve();
          JsonTable.load(dataSource.url(), rowsPointer, settings);
          details.put(name, "UP");
        } catch (Exception exception) {
          up = false;
          // The store's raw message stays out of the health response (FR-4, AC-4.2).
          details.put(name, "DOWN");
        }
        continue;
      }
      if ("postgresql".equals(dataSource.kind())) {
        try {
          probe(dataSource);
          details.put(name, "UP");
        } catch (Exception exception) {
          up = false;
          // The store's raw message stays out of the health response (FR-4, AC-4.2).
          details.put(name, "DOWN");
        }
        continue;
      }
      if ("trino".equals(dataSource.kind())) {
        try {
          probeTrino(dataSource);
          details.put(name, "UP");
        } catch (Exception exception) {
          up = false;
          // The store's raw message stays out of the health response (FR-4, AC-4.2).
          details.put(name, "DOWN");
        }
        continue;
      }
      if ("xml".equals(dataSource.kind())) {
        try {
          String rowsXpath =
              dataSource.xmlMapping() != null ? dataSource.xmlMapping().rowsXpath() : null;
          XmlTable.load(dataSource.url(), rowsXpath);
          details.put(name, "UP");
        } catch (Exception exception) {
          up = false;
          // The store's raw message stays out of the health response (FR-4, AC-4.2).
          details.put(name, "DOWN");
        }
        continue;
      }
      if (!"sparql".equals(dataSource.kind())) {
        details.put(name, "unsupported kind: " + dataSource.kind());
        up = false;
        continue;
      }
      try {
        ask(dataSource.url());
        details.put(name, "UP");
      } catch (Exception exception) {
        up = false;
        // The store's raw message stays out of the health response (FR-4, AC-4.2).
        details.put(name, "DOWN");
      }
    }
    return (up ? Health.up() : Health.down()).withDetails(details).build();
  }

  /** Opens a JDBC connection to a {@code postgresql} source and runs a trivial {@code SELECT 1}. */
  private void probe(DataSourceProperties dataSource) throws Exception {
    try (Connection connection =
            PostgresqlConnections.connect(
                dataSource.url() != null ? dataSource.url().toString() : null,
                dataSource.credentialKey(),
                secretStore);
        Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("SELECT 1")) {
      result.next();
    }
  }

  /** Opens a JDBC connection to a {@code trino} source and runs a trivial {@code SELECT 1}. */
  private void probeTrino(DataSourceProperties dataSource) throws Exception {
    try (Connection connection =
            TrinoConnections.connect(
                dataSource.url() != null ? dataSource.url().toString() : null,
                dataSource.credentialKey(),
                secretStore);
        Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("SELECT 1")) {
      result.next();
    }
  }

  /** Sends a trivial {@code ASK} query to the endpoint with the health time-out. */
  private void ask(java.net.URI endpoint) {
    long timeout = Math.min(HEALTH_TIMEOUT.toMillis(), Duration.ofSeconds(10).toMillis());
    try (QueryExecution execution =
        QueryExecutionHTTPBuilder.service(endpoint.toString())
            .httpClient(httpClient)
            .timeout(timeout, TimeUnit.MILLISECONDS)
            .query(QueryFactory.create("ASK { ?s ?p ?o }"))
            .build()) {
      execution.execAsk();
    }
  }
}
