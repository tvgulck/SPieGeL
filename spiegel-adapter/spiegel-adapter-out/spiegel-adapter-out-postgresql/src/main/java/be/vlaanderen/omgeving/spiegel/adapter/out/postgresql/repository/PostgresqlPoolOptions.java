package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import java.time.Duration;

/**
 * The module-local pooling configuration of a PostgreSQL data source (feature 063, ADR 0091). ADR
 * 0073 postponed connection pooling to a later phase; this record is that phase's entire
 * configuration surface. It is deliberately **module-local** (ADR 0028, decision 4): the adapter
 * owns its defaults and never depends on the bootstrap's configuration records, so the shared
 * {@code DataSourceProperties} and {@code ApplicationConfig} stay untouched. The price is that the
 * settings cannot yet be overridden from {@code application.yml}; wiring them into the bootstrap's
 * configuration is a central integration step (see ADR 0091, "Consequences").
 *
 * @param maxSize the maximum number of physical JDBC connections the pool keeps open, idle plus
 *     borrowed; must be at least 1. Defaults to {@value #DEFAULT_MAX_SIZE}, modest enough for the
 *     read load ADR 0073 assumes and far below PostgreSQL's own {@code max_connections} default of
 *     100, so SPieGeL never starves the other clients of the database
 * @param borrowTimeout how long {@link PostgresqlConnectionPool#borrow()} waits for a free
 *     connection when the pool is exhausted before failing with a {@link java.sql.SQLException};
 *     must be positive. Defaults to {@value #DEFAULT_BORROW_TIMEOUT_SECONDS} seconds
 * @param validationTimeout the timeout of the {@link java.sql.Connection#isValid(int)} check that
 *     runs when a pooled connection is borrowed, so a connection the database has meanwhile closed
 *     is discarded instead of handed out; must be positive. Defaults to {@value
 *     #DEFAULT_VALIDATION_TIMEOUT_SECONDS} seconds
 */
public record PostgresqlPoolOptions(
    int maxSize, Duration borrowTimeout, Duration validationTimeout) {

  /** The default maximum number of physical connections: {@value}. */
  public static final int DEFAULT_MAX_SIZE = 10;

  /** The default borrow time-out in seconds: {@value}. */
  public static final long DEFAULT_BORROW_TIMEOUT_SECONDS = 30;

  /** The default validation time-out in seconds: {@value}. */
  public static final long DEFAULT_VALIDATION_TIMEOUT_SECONDS = 5;

  public PostgresqlPoolOptions {
    if (maxSize < 1) {
      throw new IllegalArgumentException(
          "The postgresql pool maxSize must be at least 1: " + maxSize);
    }
    if (borrowTimeout == null || borrowTimeout.isZero() || borrowTimeout.isNegative()) {
      throw new IllegalArgumentException(
          "The postgresql pool borrowTimeout must be positive: " + borrowTimeout);
    }
    if (validationTimeout == null || validationTimeout.isZero() || validationTimeout.isNegative()) {
      throw new IllegalArgumentException(
          "The postgresql pool validationTimeout must be positive: " + validationTimeout);
    }
  }

  /**
   * The documented defaults: max size {@value #DEFAULT_MAX_SIZE}, borrow time-out 30 s, validation
   * time-out 5 s.
   */
  public static PostgresqlPoolOptions defaults() {
    return new PostgresqlPoolOptions(
        DEFAULT_MAX_SIZE,
        Duration.ofSeconds(DEFAULT_BORROW_TIMEOUT_SECONDS),
        Duration.ofSeconds(DEFAULT_VALIDATION_TIMEOUT_SECONDS));
  }

  /**
   * The validation time-out in whole seconds, rounded up and at least 1, as {@link
   * java.sql.Connection#isValid(int)} takes an {@code int} number of seconds.
   */
  int validationTimeoutSeconds() {
    return (int)
        Math.max(1, Math.min(Integer.MAX_VALUE, (validationTimeout.toMillis() + 999) / 1000));
  }
}
