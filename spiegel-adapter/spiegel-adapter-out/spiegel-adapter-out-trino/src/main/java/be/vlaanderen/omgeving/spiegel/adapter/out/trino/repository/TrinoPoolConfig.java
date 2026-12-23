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
 * <p>Since feature 082 (ADR 0110) the record also carries the optional <strong>validation on
 * borrow</strong>: when {@code testOnBorrow} is enabled, an idle connection must answer a cheap
 * validation query before it is handed out, and one that fails is physically closed, discarded and
 * replaced by a fresh connection — so a connection dropped by the coordinator or a network device
 * never reaches a query. Validation is <strong>off by default</strong> ({@link
 * #DEFAULT_TEST_ON_BORROW}): the validation query costs an extra round trip to the coordinator on
 * every borrow, and the eviction defaults already recycle a connection before the time limits a
 * coordinator or network device typically imposes; a deployment behind connection-dropping
 * infrastructure opts in. {@code validationTimeout} bounds that round trip so a half-broken
 * connection cannot hang a borrow.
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
 * @param testOnBorrow whether an idle connection must answer a cheap validation query before it is
 *     handed out (feature 082, ADR 0110); a connection that fails the query is physically closed,
 *     discarded and replaced by a fresh one, so a connection dropped by the coordinator or a
 *     network device never reaches a query. Defaults to {@value #DEFAULT_TEST_ON_BORROW} —
 *     <strong>off</strong>: the validation query costs an extra round trip to the coordinator on
 *     every borrow, and the eviction defaults already recycle a connection before typical
 *     infrastructure time limits, so a deployment that needs the protection opts in
 * @param validationTimeout the query time-out of the validation query on borrow (feature 082, ADR
 *     0110), bounding the extra round trip so a half-broken connection cannot hang a borrow past
 *     it; must be positive. Defaults to 5 seconds, mirroring the PostgreSQL pool's validation
 *     time-out; only used when {@code testOnBorrow} is enabled
 */
public record TrinoPoolConfig(
    int maximumPoolSize,
    Duration borrowTimeout,
    Duration idleTimeout,
    Duration maxLifetime,
    boolean testOnBorrow,
    Duration validationTimeout) {

  /** The documented default maximum pool size: {@value}. */
  public static final int DEFAULT_MAXIMUM_POOL_SIZE = 4;

  /** The documented default borrow timeout: 30 seconds. */
  public static final Duration DEFAULT_BORROW_TIMEOUT = Duration.ofSeconds(30);

  /** The documented default idle timeout: 10 minutes. */
  public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofMinutes(10);

  /** The documented default maximum connection lifetime: 30 minutes. */
  public static final Duration DEFAULT_MAX_LIFETIME = Duration.ofMinutes(30);

  /**
   * The documented default for validation on borrow: {@value} — <strong>off</strong> (feature 082,
   * ADR 0110). The validation query costs an extra round trip to the coordinator on every borrow,
   * and the eviction defaults already recycle a connection before typical infrastructure time
   * limits, so the protection is opt-in.
   */
  public static final boolean DEFAULT_TEST_ON_BORROW = false;

  /** The documented default validation-query timeout: 5 seconds (feature 082, ADR 0110). */
  public static final Duration DEFAULT_VALIDATION_TIMEOUT = Duration.ofSeconds(5);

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
    if (validationTimeout == null || validationTimeout.isZero() || validationTimeout.isNegative()) {
      throw new IllegalArgumentException(
          "The trino pool validationTimeout must be a positive duration: " + validationTimeout);
    }
  }

  /**
   * Creates a pool configuration with the pre-eviction settings and the {@link #defaults()
   * documented eviction and validation defaults} (feature 070, ADR 0098; feature 082, ADR 0110):
   * kept so existing callers of the two-argument constructor keep compiling and gain eviction with
   * the documented defaults, with validation on borrow off.
   */
  public TrinoPoolConfig(int maximumPoolSize, Duration borrowTimeout) {
    this(maximumPoolSize, borrowTimeout, DEFAULT_IDLE_TIMEOUT, DEFAULT_MAX_LIFETIME);
  }

  /**
   * Creates a pool configuration with the pre-validation settings and the {@link #defaults()
   * documented validation defaults} (feature 082, ADR 0110): kept so existing callers of the
   * four-argument constructor — among them the bootstrap's mapping of the {@code trino-pool} group
   * — keep compiling and behave exactly as before, with validation on borrow off and a 5-second
   * validation timeout.
   */
  public TrinoPoolConfig(
      int maximumPoolSize, Duration borrowTimeout, Duration idleTimeout, Duration maxLifetime) {
    this(
        maximumPoolSize,
        borrowTimeout,
        idleTimeout,
        maxLifetime,
        DEFAULT_TEST_ON_BORROW,
        DEFAULT_VALIDATION_TIMEOUT);
  }

  /**
   * The documented defaults: a maximum pool size of {@value #DEFAULT_MAXIMUM_POOL_SIZE}, a
   * 30-second borrow timeout, a 10-minute idle timeout, a 30-minute maximum lifetime, validation on
   * borrow off and a 5-second validation timeout.
   */
  public static TrinoPoolConfig defaults() {
    return new TrinoPoolConfig(
        DEFAULT_MAXIMUM_POOL_SIZE,
        DEFAULT_BORROW_TIMEOUT,
        DEFAULT_IDLE_TIMEOUT,
        DEFAULT_MAX_LIFETIME,
        DEFAULT_TEST_ON_BORROW,
        DEFAULT_VALIDATION_TIMEOUT);
  }

  /**
   * The validation timeout in whole seconds, rounded up and at least 1, as {@link
   * java.sql.Statement#setQueryTimeout(int)} takes an {@code int} number of seconds (feature 082,
   * ADR 0110).
   */
  int validationTimeoutSeconds() {
    return (int)
        Math.max(1, Math.min(Integer.MAX_VALUE, (validationTimeout.toMillis() + 999) / 1000));
  }
}
