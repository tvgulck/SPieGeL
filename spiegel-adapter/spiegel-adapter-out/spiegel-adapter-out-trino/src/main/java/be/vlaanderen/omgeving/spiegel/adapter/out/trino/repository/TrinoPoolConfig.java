package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import java.time.Duration;

/**
 * The adapter's own connection-pool configuration (ADR 0028, decision 4), module-local to the Trino
 * adapter (feature 064, ADR 0092): the bootstrap maps the YAML properties of a {@code trino} data
 * source to the adapter's own types, so the adapter never depends on the bootstrap's configuration
 * records.
 *
 * <p>The settings are deliberately <strong>module-local with documented defaults</strong>: the
 * bootstrap's {@code DataSourceProperties} has no pool group, so a repository wired by the
 * bootstrap always runs with {@link #defaults()}; only a direct user of the adapter (or a future
 * bootstrap change that appends a pool group per the insertion-position rule) can tune them. That
 * limitation is recorded in ADR 0092.
 *
 * @param maximumPoolSize the maximum number of physical JDBC connections the pool keeps open, idle
 *     and borrowed together; must be at least 1. A Trino connection is expensive (it holds
 *     coordinator and worker resources), so the default stays modest for the read-only load this
 *     adapter serves
 * @param borrowTimeout how long {@link TrinoConnectionPool#getConnection()} waits for a connection
 *     when the pool is exhausted before it fails with an {@link java.sql.SQLException}; must be
 *     positive. The default bounds a request's wait so an exhausted pool fails the request instead
 *     of queuing it forever
 */
public record TrinoPoolConfig(int maximumPoolSize, Duration borrowTimeout) {

  /** The documented default maximum pool size: {@value}. */
  public static final int DEFAULT_MAXIMUM_POOL_SIZE = 4;

  /** The documented default borrow timeout: 30 seconds. */
  public static final Duration DEFAULT_BORROW_TIMEOUT = Duration.ofSeconds(30);

  public TrinoPoolConfig {
    if (maximumPoolSize < 1) {
      throw new IllegalArgumentException(
          "The trino pool maximumPoolSize must be at least 1: " + maximumPoolSize);
    }
    if (borrowTimeout == null || borrowTimeout.isZero() || borrowTimeout.isNegative()) {
      throw new IllegalArgumentException(
          "The trino pool borrowTimeout must be a positive duration: " + borrowTimeout);
    }
  }

  /**
   * The documented defaults: a maximum pool size of {@value #DEFAULT_MAXIMUM_POOL_SIZE} and a
   * 30-second borrow timeout.
   */
  public static TrinoPoolConfig defaults() {
    return new TrinoPoolConfig(DEFAULT_MAXIMUM_POOL_SIZE, DEFAULT_BORROW_TIMEOUT);
  }
}
