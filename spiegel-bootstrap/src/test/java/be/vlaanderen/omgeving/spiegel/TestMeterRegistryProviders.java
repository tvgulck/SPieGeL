package be.vlaanderen.omgeving.spiegel;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Test stubs of the actuator's meter-registry provider (feature 071, ADR 0099): the wiring tests
 * call the bean methods of {@link ApplicationConfig} directly, outside a Spring context, so they
 * pass an {@link ObjectProvider} whose {@code getIfAvailable()} returns the registry under test —
 * or {@code null} when the test asserts the behaviour without one.
 */
final class TestMeterRegistryProviders {

  private TestMeterRegistryProviders() {}

  /**
   * A provider whose {@code getIfAvailable()} returns the given registry ({@code null} allowed).
   */
  static ObjectProvider<MeterRegistry> providing(MeterRegistry registry) {
    return new ObjectProvider<>() {
      @Override
      public MeterRegistry getIfAvailable() {
        return registry;
      }
    };
  }
}
