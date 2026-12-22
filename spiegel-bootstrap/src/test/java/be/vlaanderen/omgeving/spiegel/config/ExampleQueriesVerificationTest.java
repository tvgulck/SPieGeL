package be.vlaanderen.omgeving.spiegel.config;

import static org.junit.jupiter.api.Assertions.fail;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlQueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.QueryPort;
import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import be.vlaanderen.omgeving.spiegel.model.UserContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Build-time verification of the example queries (FR-SPARQL-04, feature 034): runs every configured
 * example of every tenant against the tenant's default data source, so that an example that no
 * longer works is noticed by the build.
 *
 * <p>The verification is opt-in: the default build has no live store to run the examples against,
 * so this test skips unless the system property {@code spiegel.examples.verify} is {@code true} (CI
 * runs {@code mvn test -Dspiegel.examples.verify=true}). Which examples would run for a given
 * configuration is unit-tested in {@link ExampleQueriesTest}, which always runs.
 */
@SpringBootTest
class ExampleQueriesVerificationTest {

  /**
   * The maximum number of results per example: the same ceiling as the {@code /sparql} endpoint
   * (ADR 0011, decision 9; NFR-OPS-02), so an example is verified exactly as a caller runs it.
   */
  private static final int MAX_RESULTS = 10_000;

  /**
   * The caller the examples run as: the public level, because the examples are listed on the front
   * page and the {@code /sparql} editor page for every caller (FR-SPARQL-04); the data source's
   * public credentials apply (FR-AC-03).
   */
  private static final UserContext PUBLIC_CALLER =
      new UserContext("example-verification", Set.of(), "public");

  @Autowired private SpiegelProperties properties;

  @Autowired private SecretStore secretStore;

  @Test
  void runsEveryConfiguredExampleAgainstTheDefaultDataSourceOfItsTenant() {
    Assumptions.assumeTrue(
        "true".equals(System.getProperty("spiegel.examples.verify")),
        "Opt-in verification of the example queries (FR-SPARQL-04, feature 034): run the build"
            + " with -Dspiegel.examples.verify=true");

    List<String> failures = new ArrayList<>();
    for (ExampleQueries.SelectedExample example : ExampleQueries.select(properties)) {
      try {
        queryPortOf(example.dataSource())
            .execute(PUBLIC_CALLER, example.query(), example.dataSource().timeout(), MAX_RESULTS);
      } catch (RuntimeException e) {
        failures.add(
            "tenant '"
                + example.tenant()
                + "', example '"
                + example.example()
                + "': "
                + e.getMessage());
      }
    }
    if (!failures.isEmpty()) {
      fail(
          "Example queries no longer work against the domain's store (FR-SPARQL-04): "
              + String.join("; ", failures));
    }
  }

  /**
   * Builds the port that runs the examples on the data source, wired like the binding of the {@code
   * /sparql} endpoint in {@code ApplicationConfig.dataSourceBindings}: a {@link SparqlQueryPort} on
   * the data source's URL with its per-level credential keys and default credential key, resolved
   * through the platform's secret store. The time-out of the binding is the data source's
   * configured {@code timeout}.
   */
  private QueryPort queryPortOf(DataSourceProperties dataSource) {
    return new SparqlQueryPort(
        dataSource.url(),
        null,
        dataSource.levelCredentialKeys(),
        dataSource.credentialKey(),
        secretStore);
  }
}
