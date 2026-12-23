package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

/**
 * A small JDK-only JDBC connection pool for a Trino data source (feature 064, ADR 0092): the
 * pooling that ADR 0076 explicitly postponed to a later phase. No external pool library — the
 * project's dependency-convergence rule and the modest read-only load favour a small implementation
 * over a dependency such as HikariCP.
 *
 * <p>Semantics, mirroring a {@code DataSource}: {@link #getConnection()} borrows a <em>logical</em>
 * connection; {@link Connection#close()} on it <strong>returns it to the pool</strong> instead of
 * closing it physically, so the existing try-with-resources code in {@link TrinoResourceRepository}
 * keeps its shape. A logical connection is a JDK dynamic proxy over the physical connection; using
 * it after its {@code close()} throws an {@link SQLException}, and closing it twice returns it only
 * once. The pool never hands out more than {@link TrinoPoolConfig#maximumPoolSize()} physical
 * connections; when none is idle and none can be created, a borrow waits up to {@link
 * TrinoPoolConfig#borrowTimeout()} and then fails with an {@link SQLException} — an exhausted pool
 * fails the request instead of queuing it forever, and the failed borrow leaks no slot.
 *
 * <p>Physical connections are created <strong>lazily</strong> on the first borrow; the credential
 * key is resolved <strong>once</strong>, at construction, through the platform's secret store (ADR
 * 0028, decision 6) — rotating the secret requires a restart, like the boot-time probe of feature
 * 049 did. A physically closed connection is never handed out again: it is discarded on borrow or
 * on return and replaced by a fresh one.
 *
 * <p>Since feature 082 (ADR 0110) the pool offers an optional <strong>validation on borrow</strong>
 * ({@link TrinoPoolConfig#testOnBorrow()}, <strong>off by default</strong>): before an
 * <em>idle</em> connection is handed out, it must answer a cheap validation query ({@value
 * #VALIDATION_QUERY}, bounded by {@link TrinoPoolConfig#validationTimeout()}), and one that fails
 * is physically closed, discarded and replaced by a fresh connection — so a connection dropped by
 * the coordinator or a network device never reaches a query. The validation query runs
 * <strong>outside the lock</strong>, like opening a fresh connection, so a slow round trip never
 * blocks other borrowers, and the expiry and {@code isClosed} checks still run first because they
 * are cheap and need no round trip. A fresh connection is handed out without validation, exactly as
 * before. Validation is off by default because it costs an extra round trip on every borrow and the
 * eviction defaults already recycle a connection before typical infrastructure time limits; when it
 * is off, the pool behaves exactly as before ({@code isClosed} only) and a connection that fails
 * mid-query has already surfaced its error to the caller. The Trino driver's own {@link
 * Connection#isValid(int)} is deliberately not used: unless the driver property {@code
 * validateConnection=true} is set, it answers {@code true} after the {@code isClosed} check without
 * any round trip (verified against trino-jdbc 484), so it cannot detect a dropped connection.
 *
 * <p>Since feature 070 (ADR 0098) the pool also <strong>evicts expired connections</strong>: a
 * connection that has been idle too long ({@link TrinoPoolConfig#idleTimeout()}) or has lived past
 * its maximum lifetime ({@link TrinoPoolConfig#maxLifetime()}) is physically closed — on return
 * instead of being pooled again, and on borrow instead of being handed out — so a borrow never
 * hands out an expired connection and the coordinator and worker resources it holds are freed.
 * Eviction is lazy: it happens on borrow and on return, not in a background sweeper thread, which
 * keeps the pool free of thread lifecycle to leak; a connection that idles until the pool closes is
 * physically closed by {@link #close()}.
 *
 * <p>{@link #close()} closes every idle physical connection and refuses new borrows; a connection
 * still borrowed when the pool closes is physically closed when it is returned, so nothing leaks.
 * The pool is closed through {@link TrinoResourceRepository#close()}.
 *
 * <p>Since feature 071 (ADR 0099) the pool meters its usage on a Micrometer registry, following the
 * pattern of ADR 0075: every successful borrow increments the counter {@value #BORROWS_METER} and
 * records its acquisition time on the timer {@value #BORROW_WAIT_METER}, a borrow that fails
 * because no connection became available within the borrow time-out increments {@value
 * #EXHAUSTIONS_METER}, and a connection physically closed because it was idle too long or past its
 * maximum lifetime increments {@value #EVICTIONS_METER} — all tagged {@code kind=trino}. The
 * registry is optional: {@code null} meters nothing and the pool behaves exactly as before.
 */
public final class TrinoConnectionPool implements AutoCloseable {

  /** The counter of successful borrows, tagged {@code kind=trino} (feature 071, ADR 0099). */
  public static final String BORROWS_METER = "spiegel.pool.borrows";

  /**
   * The timer of a borrow's acquisition time — from the call until the logical connection is handed
   * out; near zero when the pool serves from idle, up to the borrow time-out when it was exhausted
   * — tagged {@code kind=trino} (feature 071, ADR 0099).
   */
  public static final String BORROW_WAIT_METER = "spiegel.pool.borrow.wait";

  /**
   * The counter of borrows that failed because no connection became available within the borrow
   * time-out, tagged {@code kind=trino} (feature 071, ADR 0099).
   */
  public static final String EXHAUSTIONS_METER = "spiegel.pool.exhaustions";

  /**
   * The counter of connections physically closed because they were idle too long or past their
   * maximum lifetime, tagged {@code kind=trino} (feature 071, ADR 0099).
   */
  public static final String EVICTIONS_METER = "spiegel.pool.evictions";

  /** The tag that distinguishes this pool's meters from the PostgreSQL pool's. */
  private static final String KIND_TAG = "kind";

  /** This pool's kind tag value. */
  private static final String KIND = "trino";

  /**
   * The cheap query an idle connection must answer before it is handed out when validation on
   * borrow is enabled (feature 082, ADR 0110).
   */
  private static final String VALIDATION_QUERY = "SELECT 1";

  /**
   * Opens a fresh physical connection. Package-private so tests can inject a counting provider; the
   * public constructors build one from the JDBC URL and the resolved credentials.
   */
  @FunctionalInterface
  interface ConnectionProvider {
    Connection open() throws SQLException;
  }

  /**
   * A physical connection with the timestamps eviction needs: when it was opened (for the maximum
   * lifetime) and when it was last returned to the pool (for the idle time-out). The holder travels
   * with the physical connection through every borrow/return cycle.
   */
  private static final class PooledConnection {
    private final Connection physical;
    private final long createdAtNanos;
    private long idleSinceNanos;

    private PooledConnection(Connection physical, long nowNanos) {
      this.physical = physical;
      this.createdAtNanos = nowNanos;
      this.idleSinceNanos = nowNanos;
    }
  }

  private final ConnectionProvider provider;
  private final int maximumPoolSize;
  private final long borrowTimeoutNanos;
  private final long idleTimeoutNanos;
  private final long maxLifetimeNanos;
  private final boolean testOnBorrow;
  private final int validationTimeoutSeconds;
  private final LongSupplier nanoTime;
  private final MeterRegistry registry;

  private final ReentrantLock lock = new ReentrantLock();
  private final Condition returned = lock.newCondition();
  private final Deque<PooledConnection> idle = new ArrayDeque<>();

  /** Physical connections open or being opened, idle and borrowed together; guarded by the lock. */
  private int physicalCount;

  /** Guarded by the lock. */
  private boolean closed;

  /**
   * Creates a pool with the {@link TrinoPoolConfig#defaults() documented default settings}.
   *
   * @param jdbcUrl the JDBC URL, e.g. {@code jdbc:trino://trino.example.org:8080/mycatalog}
   * @param credentialKey the key of the {@code username:password} secret; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   */
  public TrinoConnectionPool(String jdbcUrl, String credentialKey, SecretStore secretStore) {
    this(jdbcUrl, credentialKey, secretStore, TrinoPoolConfig.defaults());
  }

  /**
   * Creates a pool with the given settings. The credential key is resolved once, here, and every
   * physical connection is opened with those credentials.
   *
   * @param jdbcUrl the JDBC URL, e.g. {@code jdbc:trino://trino.example.org:8080/mycatalog}
   * @param credentialKey the key of the {@code username:password} secret; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param config the pool settings
   */
  public TrinoConnectionPool(
      String jdbcUrl, String credentialKey, SecretStore secretStore, TrinoPoolConfig config) {
    this(jdbcUrl, credentialKey, secretStore, config, null);
  }

  /**
   * Creates a pool with the given settings, metering its usage on the given registry (feature 071,
   * ADR 0099). The credential key is resolved once, here, and every physical connection is opened
   * with those credentials.
   *
   * @param jdbcUrl the JDBC URL, e.g. {@code jdbc:trino://trino.example.org:8080/mycatalog}
   * @param credentialKey the key of the {@code username:password} secret; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param config the pool settings
   * @param registry the meter registry for the pool metrics; {@code null} meters nothing and the
   *     pool behaves exactly as without one
   */
  public TrinoConnectionPool(
      String jdbcUrl,
      String credentialKey,
      SecretStore secretStore,
      TrinoPoolConfig config,
      MeterRegistry registry) {
    this(providerOf(jdbcUrl, credentialKey, secretStore), config, System::nanoTime, registry);
  }

  /** Creates a pool over an injected provider; package-private for tests. */
  TrinoConnectionPool(ConnectionProvider provider, TrinoPoolConfig config) {
    this(provider, config, System::nanoTime);
  }

  /**
   * Creates a pool over an injected provider with an injectable ticker standing in for {@link
   * System#nanoTime()}, so tests can advance time by hand instead of sleeping. Package-private for
   * tests.
   */
  TrinoConnectionPool(ConnectionProvider provider, TrinoPoolConfig config, LongSupplier nanoTime) {
    this(provider, config, nanoTime, null);
  }

  /**
   * Creates a pool over an injected provider with an injectable ticker and a meter registry;
   * package-private for tests.
   */
  TrinoConnectionPool(
      ConnectionProvider provider,
      TrinoPoolConfig config,
      LongSupplier nanoTime,
      MeterRegistry registry) {
    this.provider = provider;
    this.maximumPoolSize = config.maximumPoolSize();
    this.borrowTimeoutNanos = config.borrowTimeout().toNanos();
    this.idleTimeoutNanos = config.idleTimeout().toNanos();
    this.maxLifetimeNanos = config.maxLifetime().toNanos();
    this.testOnBorrow = config.testOnBorrow();
    this.validationTimeoutSeconds = config.validationTimeoutSeconds();
    this.nanoTime = nanoTime;
    this.registry = registry;
  }

  private static ConnectionProvider providerOf(
      String jdbcUrl, String credentialKey, SecretStore secretStore) {
    Properties credentials = TrinoConnections.credentials(credentialKey, secretStore);
    return () -> DriverManager.getConnection(jdbcUrl, credentials);
  }

  /**
   * Borrows a logical connection, waiting up to the configured borrow timeout when the pool is
   * exhausted. Closing the returned connection returns it to the pool. An idle connection that has
   * expired (idle too long or past its maximum lifetime) is physically closed and never handed out;
   * the borrow continues with a fresh connection. When {@link TrinoPoolConfig#testOnBorrow()} is
   * enabled, an idle connection must also answer the validation query before it is handed out; one
   * that fails is physically closed, discarded and replaced — its slot frees, so the discard leaks
   * nothing. A fresh connection is handed out without validation, exactly as before.
   *
   * @return a logical connection; the caller closes it to return it
   * @throws SQLException when the pool is closed, when no connection becomes available within the
   *     borrow timeout, when the waiting thread is interrupted (the interrupt flag is restored), or
   *     when the driver refuses a fresh connection
   */
  public Connection getConnection() throws SQLException {
    long startedAt = nanoTime.getAsLong();
    long deadline = startedAt + borrowTimeoutNanos;
    while (true) {
      PooledConnection pooled = null;
      boolean openFresh = false;
      lock.lock();
      try {
        while (true) {
          if (closed) {
            throw new SQLException("The trino connection pool is closed.");
          }
          pooled = idle.poll();
          if (pooled != null) {
            if (isExpired(pooled, nanoTime.getAsLong())) {
              // Idle too long or past its maximum lifetime: physically close it, never hand it
              // out. The expiry check runs first: it is cheap and needs no network round trip.
              evictLocked(pooled);
              continue;
            }
            if (!isUsable(pooled.physical)) {
              // A physically closed connection is discarded, never handed out again; its slot
              // frees.
              physicalCount--;
              closeQuietly(pooled.physical);
              continue;
            }
            if (!testOnBorrow) {
              return handOut(pooled, startedAt);
            }
            break; // an idle connection to validate outside the lock, below
          }
          if (physicalCount < maximumPoolSize) {
            physicalCount++; // reserve the slot; the connection is opened outside the lock
            openFresh = true;
            break;
          }
          long remaining = deadline - nanoTime.getAsLong();
          if (remaining <= 0) {
            if (registry != null) {
              // The pool was exhausted and no connection became available within the borrow
              // timeout.
              registry.counter(EXHAUSTIONS_METER, KIND_TAG, KIND).increment();
            }
            throw new SQLException(
                "The trino connection pool is exhausted: no connection became available within the"
                    + " borrow timeout.");
          }
          try {
            returned.awaitNanos(
                remaining); // wakes on a return, a discard or close(); then re-checks
          } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for a trino connection.", exception);
          }
        }
      } finally {
        lock.unlock();
      }

      if (openFresh) {
        // Opening a connection can do network I/O, so it happens outside the lock.
        Connection fresh;
        try {
          fresh = provider.open();
        } catch (SQLException | RuntimeException error) {
          lock.lock();
          try {
            physicalCount--; // release the reserved slot and wake one waiter
            returned.signal();
          } finally {
            lock.unlock();
          }
          throw error;
        }
        lock.lock();
        try {
          if (closed) {
            // The pool closed while the connection was opening; do not leak it.
            physicalCount--;
            closeQuietly(fresh);
            throw new SQLException("The trino connection pool is closed.");
          }
          return handOut(new PooledConnection(fresh, nanoTime.getAsLong()), startedAt);
        } finally {
          lock.unlock();
        }
      }

      // Validation on borrow (feature 082, ADR 0110): the validation query is network I/O, so it
      // runs outside the lock like opening a fresh connection; the polled connection is owned by
      // this borrow meanwhile and stays counted in physicalCount either way, so nothing leaks.
      if (passesValidationQuery(pooled.physical)) {
        lock.lock();
        try {
          if (closed) {
            // The pool closed while the connection was being validated; do not leak it.
            physicalCount--;
            closeQuietly(pooled.physical);
            throw new SQLException("The trino connection pool is closed.");
          }
          return handOut(pooled, startedAt);
        } finally {
          lock.unlock();
        }
      }
      // The validation query failed: physically close the connection, free its slot, wake one
      // waiter and continue the borrow with a fresh connection or another idle one.
      lock.lock();
      try {
        physicalCount--;
        closeQuietly(pooled.physical);
        returned.signal();
      } finally {
        lock.unlock();
      }
    }
  }

  /**
   * Hands a pooled connection out as a logical one, metering the borrow and its acquisition time
   * (feature 071, ADR 0099).
   */
  private Connection handOut(PooledConnection pooled, long startedAtNanos) {
    if (registry != null) {
      registry.counter(BORROWS_METER, KIND_TAG, KIND).increment();
      registry
          .timer(BORROW_WAIT_METER, KIND_TAG, KIND)
          .record(nanoTime.getAsLong() - startedAtNanos, TimeUnit.NANOSECONDS);
    }
    return logical(pooled);
  }

  /**
   * Physically closes a connection that expired — idle too long or past its maximum lifetime —
   * frees its slot and meters the eviction (feature 071, ADR 0099). Used only at the expiry checks,
   * never for a broken connection or a close drain, which are not evictions. The lock must be held.
   */
  private void evictLocked(PooledConnection pooled) {
    if (registry != null) {
      registry.counter(EVICTIONS_METER, KIND_TAG, KIND).increment();
    }
    physicalCount--;
    closeQuietly(pooled.physical);
  }

  /**
   * Returns a physical connection to the pool, or discards it when the pool is closed, the
   * connection has lived past its maximum lifetime, or the connection is physically closed. Called
   * by the logical connection's {@code close()}.
   */
  private void release(PooledConnection pooled) {
    lock.lock();
    try {
      if (closed) {
        physicalCount--;
        closeQuietly(pooled.physical);
      } else if (isLifetimeExpired(pooled, nanoTime.getAsLong())) {
        // Lived too long: physically close it instead of returning it to the pool.
        evictLocked(pooled);
      } else if (!isUsable(pooled.physical)) {
        physicalCount--;
        closeQuietly(pooled.physical);
      } else {
        pooled.idleSinceNanos = nanoTime.getAsLong();
        idle.offer(pooled);
      }
      returned.signal(); // an idle connection or a freed slot: wake one waiter
    } finally {
      lock.unlock();
    }
  }

  /**
   * Closes the pool: every idle physical connection is closed — including ones that have expired
   * while idle —, new borrows are refused, and a connection still borrowed is physically closed
   * when it is returned. Idle connections are never leaked.
   */
  @Override
  public void close() {
    lock.lock();
    try {
      if (closed) {
        return;
      }
      closed = true;
      returned.signalAll(); // waiters wake and refuse
      PooledConnection pooled;
      while ((pooled = idle.poll()) != null) {
        physicalCount--;
        closeQuietly(pooled.physical);
      }
    } finally {
      lock.unlock();
    }
  }

  /** The number of idle physical connections; package-private, for tests and monitoring. */
  int idleCount() {
    lock.lock();
    try {
      return idle.size();
    } finally {
      lock.unlock();
    }
  }

  /** The number of borrowed (logical) connections; package-private, for tests and monitoring. */
  int borrowedCount() {
    lock.lock();
    try {
      return physicalCount - idle.size();
    } finally {
      lock.unlock();
    }
  }

  /** Whether a pooled connection has been idle too long or has lived past its maximum lifetime. */
  private boolean isExpired(PooledConnection pooled, long nowNanos) {
    return nowNanos - pooled.idleSinceNanos >= idleTimeoutNanos
        || nowNanos - pooled.createdAtNanos >= maxLifetimeNanos;
  }

  /** Whether a physical connection has lived past its maximum lifetime. */
  private boolean isLifetimeExpired(PooledConnection pooled, long nowNanos) {
    return nowNanos - pooled.createdAtNanos >= maxLifetimeNanos;
  }

  /**
   * A connection is usable when the driver does not report it closed. This is the cheap check that
   * runs on borrow and on return; the optional validation query on borrow is a separate check
   * ({@link #passesValidationQuery(Connection)}, feature 082, ADR 0110).
   */
  private static boolean isUsable(Connection connection) {
    try {
      return !connection.isClosed();
    } catch (SQLException exception) {
      return false;
    }
  }

  /**
   * Whether a physical connection answers the cheap validation query (feature 082, ADR 0110): a
   * {@value #VALIDATION_QUERY} with the configured query timeout, so a connection dropped by the
   * coordinator or a network device fails here instead of mid-query, and a half-broken connection
   * cannot hang the borrow past the validation timeout. Any {@link SQLException} — a dropped
   * connection, a refused timeout — fails the validation, and the caller discards the connection.
   * Runs outside the lock, like opening a fresh connection. The driver's own {@link
   * Connection#isValid(int)} is deliberately not used: without the driver property {@code
   * validateConnection=true} it does no round trip and cannot detect a dropped connection.
   */
  private boolean passesValidationQuery(Connection physical) {
    try (Statement statement = physical.createStatement()) {
      statement.setQueryTimeout(validationTimeoutSeconds);
      try (ResultSet result = statement.executeQuery(VALIDATION_QUERY)) {
        return result.next();
      }
    } catch (SQLException exception) {
      return false;
    }
  }

  private static void closeQuietly(Connection connection) {
    try {
      connection.close();
    } catch (SQLException exception) {
      // Closing a broken connection is best-effort; it is discarded either way.
    }
  }

  /**
   * Wraps a physical connection in a logical one: {@code close()} returns it to the pool (once),
   * {@code isClosed()} reports the logical state, and any other use after {@code close()} throws an
   * {@link SQLException}.
   */
  private Connection logical(PooledConnection pooled) {
    AtomicBoolean logicallyClosed = new AtomicBoolean();
    return (Connection)
        Proxy.newProxyInstance(
            Connection.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
              switch (method.getName()) {
                case "close":
                  if (logicallyClosed.compareAndSet(false, true)) {
                    release(pooled);
                  }
                  return null;
                case "isClosed":
                  return logicallyClosed.get() || pooled.physical.isClosed();
                case "toString":
                  return "TrinoPooledConnection[" + pooled.physical + "]";
                case "hashCode":
                  return System.identityHashCode(proxy);
                case "equals":
                  return proxy == args[0];
                default:
                  if (logicallyClosed.get()) {
                    throw new SQLException("The connection is closed.");
                  }
                  try {
                    return method.invoke(pooled.physical, args);
                  } catch (InvocationTargetException exception) {
                    throw exception.getCause();
                  }
              }
            });
  }
}
