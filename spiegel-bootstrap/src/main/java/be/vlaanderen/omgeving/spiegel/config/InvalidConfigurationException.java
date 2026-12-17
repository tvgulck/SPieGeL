package be.vlaanderen.omgeving.spiegel.config;

import java.util.List;

/**
 * Thrown at start-up when the configuration breaks one or more validation rules (AC-5.4). The
 * service refuses to start and names each violation.
 */
public class InvalidConfigurationException extends RuntimeException {

  private final List<String> violations;

  public InvalidConfigurationException(List<String> violations) {
    super("Invalid SPieGeL configuration: " + String.join("; ", violations));
    this.violations = List.copyOf(violations);
  }

  public List<String> getViolations() {
    return violations;
  }
}
