package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A small JDK-only JDBC connection pool for a PostgreSQL data source (feature 063, ADR 0091),
 * implementing the pooling ADR 0073 explicitly postponed ("a pooled {@code DataSource} is a later
 * phase that touches only {@code PostgresqlConnections}"). Phase 1 opened a fresh {@code
 * DriverManager} connection per query; this pool keeps up to {@link PostgresqlPoolOptions#maxSize()
 * maxSize} physical connections open and hands them out as logical connections whose {@link
 * Connection#close()} returns them to the pool instead of closing them.
 *
 * <p>The pool is deliberately minimal — no new dependency (HikariCP and friends were considered and
 * rejected, see ADR 0091): a bounded {@link ArrayBlockingQueue} of idle physical connections, an
 * atomic counter of the physical connections open (idle plus borrowed), validation on borrow
 * through {@link Connection#isValid(int)} so a connection the database has meanwhile closed is
 * discarded instead of handed out, and a bounded wait when the pool is exhausted. Physical
 * connections are created through {@link PostgresqlConnections#connect(String, String,
 * SecretStore)}, so the credential-key resolution of feature 046 is unchanged.
 *
 * <p>A logical connection is a JDK dynamic proxy over the physical one: every method delegates,
 * except {@code close()} (returns the connection to the pool, idempotently) and {@code isClosed()}
 * (also {@code true} once the logical connection is returned). Borrowing after {@link #close()}
 * fails with a {@link SQLException}; connections still borrowed when the pool closes are physically
 * closed when they are returned.
 */
public final class PostgresqlConnectionPool implements AutoCloseable {

  private final String jdbcUrl;
  private final String credentialKey;
  private final SecretStore secretStore;
  private final PostgresqlPoolOptions options;
  private final BlockingQueue<Connection> idle;
  private final AtomicInteger physicalCount = new AtomicInteger();
  private final AtomicInteger totalCreated = new AtomicInteger();
  private final AtomicBoolean closed = new AtomicBoolean();

  /**
   * Creates a pool for the given JDBC URL and credentials. The pool opens no connection until the
   * first {@link #borrow()}.
   *
   * @param jdbcUrl the JDBC URL, e.g. {@code jdbc:postgresql://db.example.org:5432/mydb}
   * @param credentialKey the key of the {@code username:password} secret; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param options the pool size and time-outs; must not be {@code null}
   */
  public PostgresqlConnectionPool(
      String jdbcUrl,
      String credentialKey,
      SecretStore secretStore,
      PostgresqlPoolOptions options) {
    if (options == null) {
      throw new IllegalArgumentException("The postgresql pool options must not be null.");
    }
    this.jdbcUrl = jdbcUrl;
    this.credentialKey = credentialKey;
    this.secretStore = secretStore;
    this.options = options;
    // The queue never holds more than maxSize connections (there are never more physical
    // connections than maxSize), so a returning connection always fits.
    this.idle = new ArrayBlockingQueue<>(options.maxSize());
  }

  /**
   * Borrows a logical connection, waiting at most the configured borrow time-out when the pool is
   * exhausted. The caller must close the connection; {@code close()} returns it to the pool.
   *
   * @return a logical connection; the caller returns it with {@code close()}
   * @throws SQLException when the pool is closed, when the wait for a free connection times out, or
   *     when the driver refuses a new physical connection
   */
  public Connection borrow() throws SQLException {
    long deadline = System.nanoTime() + options.borrowTimeout().toNanos();
    while (true) {
      if (closed.get()) {
        throw new SQLException("The postgresql connection pool is closed.");
      }
      Connection physical = idle.poll();
      if (physical == null) {
        physical = tryGrow();
        if (physical != null) {
          // A fresh connection needs no validation.
          return wrap(physical);
        }
        // The pool is exhausted: wait for a connection to be returned.
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0) {
          throw timeoutException();
        }
        try {
          physical = idle.poll(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException exception) {
          Thread.currentThread().interrupt();
          throw new SQLException(
              "Interrupted while waiting for a free postgresql connection.", exception);
        }
        if (physical == null) {
          throw timeoutException();
        }
      }
      if (isUsable(physical)) {
        return wrap(physical);
      }
      // A connection the database has meanwhile closed: discard it and try again; discarding
      // frees room for a fresh one on the next round.
      discard(physical);
    }
  }

  /**
   * Creates one physical connection when the pool is below its maximum size; returns {@code null}
   * when the pool is exhausted. The caller must have observed an empty idle queue.
   */
  private Connection tryGrow() throws SQLException {
    while (true) {
      if (closed.get()) {
        throw new SQLException("The postgresql connection pool is closed.");
      }
      int count = physicalCount.get();
      if (count >= options.maxSize()) {
        return null;
      }
      if (physicalCount.compareAndSet(count, count + 1)) {
        try {
          Connection physical = PostgresqlConnections.connect(jdbcUrl, credentialKey, secretStore);
          totalCreated.incrementAndGet();
          return physical;
        } catch (SQLException | RuntimeException exception) {
          physicalCount.decrementAndGet();
          throw exception;
        }
      }
    }
  }

  /** Whether a pooled connection can still be handed out: open, and valid for the database. */
  private boolean isUsable(Connection physical) {
    try {
      return !physical.isClosed() && physical.isValid(options.validationTimeoutSeconds());
    } catch (SQLException exception) {
      return false;
    }
  }

  /** Physically closes a connection and frees its slot in the pool. */
  private void discard(Connection physical) {
    try {
      physical.close();
    } catch (SQLException exception) {
      // Ignored: the connection is broken or already closed anyway.
    }
    physicalCount.decrementAndGet();
  }

  /**
   * Returns a physical connection to the pool, or physically closes it when the pool has closed or
   * the connection is no longer open. Called by the logical connection's {@code close()}.
   */
  private void release(Connection physical) {
    if (closed.get()) {
      discard(physical);
      return;
    }
    try {
      if (physical.isClosed()) {
        physicalCount.decrementAndGet();
        return;
      }
    } catch (SQLException exception) {
      discard(physical);
      return;
    }
    idle.offer(physical);
    // Close raced with the return: take the connection back out and close it after all.
    if (closed.get() && idle.remove(physical)) {
      discard(physical);
    }
  }

  /**
   * Wraps a physical connection in a logical one whose {@code close()} returns it to the pool
   * instead of closing it. Every other method delegates to the physical connection.
   */
  private Connection wrap(Connection physical) {
    AtomicBoolean returned = new AtomicBoolean();
    return (Connection)
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
              String name = method.getName();
              if (name.equals("close") && method.getParameterCount() == 0) {
                if (returned.compareAndSet(false, true)) {
                  release(physical);
                }
                return null;
              }
              if (name.equals("isClosed") && method.getParameterCount() == 0) {
                return returned.get() || physical.isClosed();
              }
              try {
                return method.invoke(physical, args);
              } catch (InvocationTargetException exception) {
                throw exception.getTargetException();
              }
            });
  }

  private SQLException timeoutException() {
    Duration timeout = options.borrowTimeout();
    String text =
        timeout.toMillis() % 1000 == 0 ? timeout.getSeconds() + " s" : timeout.toMillis() + " ms";
    return new SQLException(
        "No free postgresql connection within the borrow time-out of "
            + text
            + " (pool maxSize "
            + options.maxSize()
            + ").");
  }

  /**
   * Closes the pool: every idle physical connection is physically closed, and connections still
   * borrowed are physically closed when they are returned. Borrowing after the close fails.
   */
  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      Connection physical;
      while ((physical = idle.poll()) != null) {
        discard(physical);
      }
    }
  }

  /** The number of physical connections currently open, idle plus borrowed. */
  public int physicalCount() {
    return physicalCount.get();
  }

  /** The number of physical connections currently idle in the pool. */
  public int idleCount() {
    return idle.size();
  }

  /** The total number of physical connections opened since the pool was created. */
  public int totalCreated() {
    return totalCreated.get();
  }

  /** Whether the pool has been closed. */
  public boolean isClosed() {
    return closed.get();
  }
}
