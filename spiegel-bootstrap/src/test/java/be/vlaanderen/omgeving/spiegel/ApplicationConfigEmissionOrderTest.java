package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.out.sparqlendpoint.repository.SparqlEndpointRepository;
import be.vlaanderen.omgeving.spiegel.application.port.out.ResourceRepository;
import be.vlaanderen.omgeving.spiegel.config.DataSourceProperties;
import be.vlaanderen.omgeving.spiegel.config.SpiegelProperties;
import java.lang.reflect.Field;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;

/**
 * Wiring tests of the opt-in emission-order capability (feature 099, ADR 0127): the bootstrap maps
 * an absent, false or true data-source setting into the per-source SPARQL repository. Absent and
 * false are preservation pins; true is the behavioural red-first case.
 */
class ApplicationConfigEmissionOrderTest {

  @Test
  void anAbsentEmissionOrderSettingDisablesCapture() throws Exception {
    assertThat(captureEnabled(bind(null))).isFalse();
  }

  @Test
  void anExplicitFalseEmissionOrderSettingDisablesCapture() throws Exception {
    assertThat(captureEnabled(bind(false))).isFalse();
  }

  @Test
  void aTrueEmissionOrderSettingEnablesCapture() throws Exception {
    assertThat(captureEnabled(bind(true))).isTrue();
  }

  private static DataSourceProperties bind(Boolean emissionOrder) {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("spiegel.data-sources.store.kind", "sparql")
            .withProperty("spiegel.data-sources.store.url", "https://example.org/sparql");
    if (emissionOrder != null) {
      environment.setProperty(
          "spiegel.data-sources.store.emission-order", emissionOrder.toString());
    }
    SpiegelProperties properties =
        Binder.get(environment).bind("spiegel", SpiegelProperties.class).get();
    return properties.dataSources().get("store");
  }

  private static boolean captureEnabled(DataSourceProperties dataSource) throws Exception {
    ResourceRepository repository =
        ApplicationConfig.repositoryOf(
            dataSource, (resource, profile) -> java.util.List.of(), key -> Optional.empty(), null);
    assertThat(repository).isInstanceOf(SparqlEndpointRepository.class);
    Field field = SparqlEndpointRepository.class.getDeclaredField("emissionOrderEnabled");
    field.setAccessible(true);
    return field.getBoolean(repository);
  }
}
