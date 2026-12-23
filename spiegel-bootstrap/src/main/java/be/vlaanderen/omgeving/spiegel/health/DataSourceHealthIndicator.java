package be.vlaanderen.omgeving.spiegel.health;

import be.vlaanderen.omgeving.spiegel.adapter.out.csv.CsvTable;
import be.vlaanderen.omgeving.spiegel.adapter.out.json.JsonTable;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import java.net.http.HttpClient;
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
 * the JSON file and resolves its rows pointer the same way. The overall status is {@code UP} when
 * every source answers and {@code DOWN} otherwise, so the platform's probes see a failing store.
 */
public class DataSourceHealthIndicator implements HealthIndicator {

  /** The time-out of a health check, capped so a hanging store never blocks the probe long. */
  private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(5);

  private final Map<String, DataSourceProperties> dataSources;
  private final HttpClient httpClient;

  public DataSourceHealthIndicator(SpiegelProperties properties) {
    this(properties, HttpClient.newBuilder().connectTimeout(HEALTH_TIMEOUT).build());
  }

  DataSourceHealthIndicator(SpiegelProperties properties, HttpClient httpClient) {
    this.dataSources = properties.dataSources();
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
          CsvTable.load(dataSource.url());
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
          JsonTable.load(dataSource.url(), rowsPointer);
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
