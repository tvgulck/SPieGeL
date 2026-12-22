package be.vlaanderen.omgeving.spiegel.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;

/**
 * The example SPARQL queries of the configuration (FR-SPARQL-04): loads them from their {@code .rq}
 * files under version control and selects the ones the build-time verification runs. Shared by the
 * bootstrap configuration ({@code ApplicationConfig.examplesOf}, which loads the examples at boot)
 * and by the build-time verification of the examples against the domain's store (feature 034), so
 * that both read an example the same way.
 */
public final class ExampleQueries {

  private ExampleQueries() {}

  /**
   * One example query selected for the build-time verification (FR-SPARQL-04, feature 034): the
   * example of one tenant, its query text, and the tenant's default data source to run it against.
   *
   * @param tenant the name of the tenant that configures the example
   * @param example the name of the example, as configured
   * @param query the query text, loaded from the example's {@code .rq} file
   * @param dataSource the tenant's default data source, a SPARQL data source
   */
  public record SelectedExample(
      String tenant, String example, String query, DataSourceProperties dataSource) {}

  /**
   * The query text of one example, read from its {@code .rq} file as UTF-8. A {@code classpath:}
   * prefix and leading slashes are stripped; the file is read from the classpath. A missing file
   * fails with an {@link IllegalStateException}.
   *
   * @param file the configured file of the example, e.g. {@code
   *     classpath:/examples/count-resources.rq}
   * @return the query text
   */
  public static String loadQuery(String file) {
    String path = file.startsWith("classpath:") ? file.substring("classpath:".length()) : file;
    while (path.startsWith("/")) {
      path = path.substring(1);
    }
    try (var in = new ClassPathResource(path).getInputStream()) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("Example query file not found on the classpath: " + file, e);
    }
  }

  /**
   * Selects the example queries that the build-time verification runs (FR-SPARQL-04, feature 034):
   * every configured example of every tenant whose default data source is a SPARQL data source,
   * with the query text loaded from its {@code .rq} file. A tenant without examples, without a
   * default data source, or whose default data source is not configured or not a SPARQL data source
   * contributes nothing — an unknown {@code default-data-source} is already refused at boot by the
   * {@link ConfigurationValidator} (AC-5.7).
   *
   * @param properties the bound configuration
   * @return the selected examples, each with its tenant's default data source
   */
  public static List<SelectedExample> select(SpiegelProperties properties) {
    Map<String, DataSourceProperties> dataSources =
        properties.dataSources() != null ? properties.dataSources() : Map.of();
    Map<String, TenantProperties> tenants =
        properties.tenants() != null ? properties.tenants() : Map.of();
    List<SelectedExample> selected = new ArrayList<>();
    tenants.forEach(
        (tenantName, tenant) -> {
          DataSourceProperties dataSource = defaultDataSourceOf(tenant, dataSources);
          if (dataSource == null) {
            return;
          }
          tenant
              .examples()
              .forEach(
                  example ->
                      selected.add(
                          new SelectedExample(
                              tenantName, example.name(), loadQuery(example.file()), dataSource)));
        });
    return selected;
  }

  /**
   * The tenant's default data source when it is a configured SPARQL data source, otherwise {@code
   * null} (the tenant has nothing to verify its examples against).
   */
  private static DataSourceProperties defaultDataSourceOf(
      TenantProperties tenant, Map<String, DataSourceProperties> dataSources) {
    if (tenant.defaultDataSource() == null) {
      return null;
    }
    DataSourceProperties dataSource = dataSources.get(tenant.defaultDataSource());
    if (dataSource == null || !"sparql".equals(dataSource.kind())) {
      return null;
    }
    return dataSource;
  }
}
