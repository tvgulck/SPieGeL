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
 * <p>Since feature 070 (ADR 0098) the record also carries the eviction settings: a connection idle
 * too long ({@code idleTimeout}) or past its maximum lifetime ({@code maxLifetime}) is physically
 * closed instead of returned to the pool, and a borrow never hands out an expired connection —
 * which for Trino also frees the coordinator and worker resources a connection holds.
 *
 * @param maximumPoolSize the maximum number of physical JDBC connections the pool keeps open, idle
 *     and borrowed together; must be at least 1. A Trino connection is expensive (it holds
 *     coordinator and worker resources), so the default stays modest for the read-only load this
 *     adapter serves
 * @param borrowTimeout how long {@link TrinoConnectionPool#getConnection()} waits for a connection
 *     when the pool is exhausted before it fails with an {@link java.sql.SQLException}; must be
 *     positive. The default bounds a request's wait so an exhausted pool fails the request instead
 *     of queuing it forever
 * @param idleTimeout how long a returned connection may sit idle in the pool before it is
 *     physically closed instead of handed out again (feature 070, ADR 0098); must be positive.
 *     Defaults to 10 minutes, mirroring the well-known HikariCP default
 * @param maxLifetime the maximum time a physical connection may live, from the moment it is opened
 *     (feature 070, ADR 0098); a connection past its lifetime is physically closed on return or on
 *     borrow, never handed out again; must be positive. Defaults to 30 minutes, mirroring the
 *     well-known HikariCP default and staying below the connection time limits a coordinator or
 *     network device typically imposes
 */
public record TrinoPoolConfig(
    int maximumPoolSize, Duration borrowTimeout, Duration idleTimeout, Duration maxLifetime) {

  /** The documented default maximum pool size: {@value}. */
  public static final int DEFAULT_MAXIMUM_POOL_SIZE = 4;

  /** The documented default borrow timeout: 30 seconds. */
  public static final Duration DEFAULT_BORROW_TIMEOUT = Duration.ofSeconds(30);

  /** The documented default idle timeout: 10 minutes. */
  public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofMinutes(10);

  /** The documented default maximum connection lifetime: 30 minutes. */
  public static final Duration DEFAULT_MAX_LIFETIME = Duration.ofMinutes(30);

  public TrinoPoolConfig {
    if (maximumPoolSize < 1) {
      throw new IllegalArgumentException(
          "The trino pool maximumPoolSize must be at least 1: " + maximumPoolSize);
    }
    if (borrowTimeout == null || borrowTimeout.isZero() || borrowTimeout.isNegative()) {
      throw new IllegalArgumentException(
          "The trino pool borrowTimeout must be a positive duration: " + borrowTimeout);
    }
    if (idleTimeout == null || idleTimeout.isZero() || idleTimeout.isNegative()) {
      throw new IllegalArgumentException(
          "The trino pool idleTimeout must be a positive duration: " + idleTimeout);
    }
    if (maxLifetime == null || maxLifetime.isZero() || maxLifetime.isNegative()) {
      throw new IllegalArgumentException(
          "The trino pool maxLifetime must be a positive duration: " + maxLifetime);
    }
  }

  /**
   * Creates a pool configuration with the pre-eviction settings and the {@link #defaults()
   * documented eviction defaults} (feature 070, ADR 0098): kept so existing callers of the
   * two-argument constructor keep compiling and gain eviction with the documented defaults.
   */
  public TrinoPoolConfig(int maximumPoolSize, Duration borrowTimeout) {
    this(maximumPoolSize, borrowTimeout, DEFAULT_IDLE_TIMEOUT, DEFAULT_MAX_LIFETIME);
  }

  /**
   * The documented defaults: a maximum pool size of {@value #DEFAULT_MAXIMUM_POOL_SIZE}, a
   * 30-second borrow timeout, a 10-minute idle timeout and a 30-minute maximum lifetime.
   */
  public static TrinoPoolConfig defaults() {
    return new TrinoPoolConfig(
        DEFAULT_MAXIMUM_POOL_SIZE,
        DEFAULT_BORROW_TIMEOUT,
        DEFAULT_IDLE_TIMEOUT,
        DEFAULT_MAX_LIFETIME);
  }
}
