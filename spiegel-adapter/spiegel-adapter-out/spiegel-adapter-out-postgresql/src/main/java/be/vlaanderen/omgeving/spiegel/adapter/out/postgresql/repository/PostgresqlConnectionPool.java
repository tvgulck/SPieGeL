package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import be.vlaanderen.omgeving.spiegel.application.port.out.SecretStore;
import io.micrometer.core.instrument.MeterRegistry;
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
import java.util.function.LongSupplier;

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
 * <p>Since feature 070 (ADR 0098) the pool also <strong>evicts expired connections</strong>: a
 * connection that has been idle too long ({@link PostgresqlPoolOptions#idleTimeout()}) or has lived
 * past its maximum lifetime ({@link PostgresqlPoolOptions#maxLifetime()}) is physically closed — on
 * return instead of being pooled again, and on borrow instead of being handed out — so a borrow
 * never hands out an expired connection. Eviction is lazy: it happens on borrow and on return, not
 * in a background sweeper thread, which keeps the pool free of thread lifecycle to leak; a
 * connection that idles until the pool closes is physically closed by {@link #close()}.
 *
 * <p>A logical connection is a JDK dynamic proxy over the physical one: every method delegates,
 * except {@code close()} (returns the connection to the pool, idempotently) and {@code isClosed()}
 * (also {@code true} once the logical connection is returned). Borrowing after {@link #close()}
 * fails with a {@link SQLException}; connections still borrowed when the pool closes are physically
 * closed when they are returned.
 *
 * <p>Since feature 071 (ADR 0099) the pool meters its usage on a Micrometer registry, following the
 * pattern of ADR 0075: every successful borrow increments the counter {@value #BORROWS_METER} and
 * records its acquisition time on the timer {@value #BORROW_WAIT_METER}, a borrow that fails
 * because no connection became available within the borrow time-out increments {@value
 * #EXHAUSTIONS_METER}, and a connection physically closed because it was idle too long or past its
 * maximum lifetime increments {@value #EVICTIONS_METER} — all tagged {@code kind=postgresql}. The
 * registry is optional: {@code null} meters nothing and the pool behaves exactly as before.
 */
public final class PostgresqlConnectionPool implements AutoCloseable {

  /** The counter of successful borrows, tagged {@code kind=postgresql} (feature 071, ADR 0099). */
  public static final String BORROWS_METER = "spiegel.pool.borrows";

  /**
   * The timer of a borrow's acquisition time — from the call until the logical connection is handed
   * out; near zero when the pool serves from idle, up to the borrow time-out when it was exhausted
   * — tagged {@code kind=postgresql} (feature 071, ADR 0099).
   */
  public static final String BORROW_WAIT_METER = "spiegel.pool.borrow.wait";

  /**
   * The counter of borrows that failed because no connection became available within the borrow
   * time-out, tagged {@code kind=postgresql} (feature 071, ADR 0099).
   */
  public static final String EXHAUSTIONS_METER = "spiegel.pool.exhaustions";

  /**
   * The counter of connections physically closed because they were idle too long or past their
   * maximum lifetime, tagged {@code kind=postgresql} (feature 071, ADR 0099).
   */
  public static final String EVICTIONS_METER = "spiegel.pool.evictions";

  /** The tag that distinguishes this pool's meters from the Trino pool's. */
  private static final String KIND_TAG = "kind";

  /** This pool's kind tag value. */
  private static final String KIND = "postgresql";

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

  private final String jdbcUrl;
  private final String credentialKey;
  private final SecretStore secretStore;
  private final PostgresqlPoolOptions options;
  private final LongSupplier nanoTime;
  private final MeterRegistry registry;
  private final BlockingQueue<PooledConnection> idle;
  private final AtomicInteger physicalCount = new AtomicInteger();
  private final AtomicInteger totalCreated = new AtomicInteger();
  private final AtomicBoolean closed = new AtomicBoolean();

  /**
   * Creates a pool for the given JDBC URL and credentials, without metrics. The pool opens no
   * connection until the first {@link #borrow()}.
   *
   * @param jdbcUrl the JDBC URL, e.g. {@code jdbc:postgresql://db.example.org:5432/mydb}
   * @param credentialKey the key of the {@code username:password} secret; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param options the pool size, time-outs and eviction settings; must not be {@code null}
   */
  public PostgresqlConnectionPool(
      String jdbcUrl,
      String credentialKey,
      SecretStore secretStore,
      PostgresqlPoolOptions options) {
    this(jdbcUrl, credentialKey, secretStore, options, (MeterRegistry) null);
  }

  /**
   * Creates a pool for the given JDBC URL and credentials, metering its usage on the given registry
   * (feature 071, ADR 0099). The pool opens no connection until the first {@link #borrow()}.
   *
   * @param jdbcUrl the JDBC URL, e.g. {@code jdbc:postgresql://db.example.org:5432/mydb}
   * @param credentialKey the key of the {@code username:password} secret; may be {@code null}
   * @param secretStore the platform's secret store; may be {@code null}
   * @param options the pool size, time-outs and eviction settings; must not be {@code null}
   * @param registry the meter registry for the pool metrics; {@code null} meters nothing and the
   *     pool behaves exactly as without one
   */
  public PostgresqlConnectionPool(
      String jdbcUrl,
      String credentialKey,
      SecretStore secretStore,
      PostgresqlPoolOptions options,
      MeterRegistry registry) {
    this(jdbcUrl, credentialKey, secretStore, options, System::nanoTime, registry);
  }

  /**
   * Creates a pool with an injectable ticker standing in for {@link System#nanoTime()}, so tests
   * can advance time by hand instead of sleeping. Package-private: the public constructors use the
   * system ticker.
   */
  PostgresqlConnectionPool(
      String jdbcUrl,
      String credentialKey,
      SecretStore secretStore,
      PostgresqlPoolOptions options,
      LongSupplier nanoTime) {
    this(jdbcUrl, credentialKey, secretStore, options, nanoTime, null);
  }

  /** Creates a pool with an injectable ticker and a meter registry; package-private for tests. */
  PostgresqlConnectionPool(
      String jdbcUrl,
      String credentialKey,
      SecretStore secretStore,
      PostgresqlPoolOptions options,
      LongSupplier nanoTime,
      MeterRegistry registry) {
    if (options == null) {
      throw new IllegalArgumentException("The postgresql pool options must not be null.");
    }
    this.jdbcUrl = jdbcUrl;
    this.credentialKey = credentialKey;
    this.secretStore = secretStore;
    this.options = options;
    this.nanoTime = nanoTime;
    this.registry = registry;
    // The queue never holds more than maxSize connections (there are never more physical
    // connections than maxSize), so a returning connection always fits.
    this.idle = new ArrayBlockingQueue<>(options.maxSize());
  }

  /**
   * Borrows a logical connection, waiting at most the configured borrow time-out when the pool is
   * exhausted. The caller must close the connection; {@code close()} returns it to the pool. An
   * idle connection that has expired (idle too long or past its maximum lifetime) is physically
   * closed and never handed out; the borrow continues with a fresh connection.
   *
   * @return a logical connection; the caller returns it with {@code close()}
   * @throws SQLException when the pool is closed, when the wait for a free connection times out, or
   *     when the driver refuses a new physical connection
   */
  public Connection borrow() throws SQLException {
    long startedAt = nanoTime.getAsLong();
    long deadline = startedAt + options.borrowTimeout().toNanos();
    while (true) {
      if (closed.get()) {
        throw new SQLException("The postgresql connection pool is closed.");
      }
      PooledConnection pooled = idle.poll();
      if (pooled == null) {
        pooled = tryGrow();
        if (pooled != null) {
          // A fresh connection needs no validation and has just been created: not expired.
          return handOut(pooled, startedAt);
        }
        // The pool is exhausted: wait for a connection to be returned.
        long remaining = deadline - nanoTime.getAsLong();
        if (remaining <= 0) {
          throw timeoutException();
        }
        try {
          pooled = idle.poll(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException exception) {
          Thread.currentThread().interrupt();
          throw new SQLException(
              "Interrupted while waiting for a free postgresql connection.", exception);
        }
        if (pooled == null) {
          throw timeoutException();
        }
      }
      if (isExpired(pooled, nanoTime.getAsLong())) {
        // Idle too long or past its maximum lifetime: physically close it, never hand it out;
        // discarding frees room for a fresh one on the next round.
        evict(pooled);
        continue;
      }
      if (isUsable(pooled.physical)) {
        return handOut(pooled, startedAt);
      }
      // A connection the database has meanwhile closed: discard it and try again; discarding
      // frees room for a fresh one on the next round.
      discard(pooled.physical);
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
    return wrap(pooled);
  }

  /**
   * Creates one physical connection when the pool is below its maximum size; returns {@code null}
   * when the pool is exhausted. The caller must have observed an empty idle queue.
   */
  private PooledConnection tryGrow() throws SQLException {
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
          return new PooledConnection(physical, nanoTime.getAsLong());
        } catch (SQLException | RuntimeException exception) {
          physicalCount.decrementAndGet();
          throw exception;
        }
      }
    }
  }

  /** Whether a pooled connection has been idle too long or has lived past its maximum lifetime. */
  private boolean isExpired(PooledConnection pooled, long nowNanos) {
    return isIdleExpired(pooled, nowNanos) || isLifetimeExpired(pooled, nowNanos);
  }

  /** Whether a pooled connection has sat idle in the pool longer than the idle time-out. */
  private boolean isIdleExpired(PooledConnection pooled, long nowNanos) {
    return nowNanos - pooled.idleSinceNanos >= options.idleTimeout().toNanos();
  }

  /** Whether a physical connection has lived past its maximum lifetime. */
  private boolean isLifetimeExpired(PooledConnection pooled, long nowNanos) {
    return nowNanos - pooled.createdAtNanos >= options.maxLifetime().toNanos();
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
   * Physically closes a connection that expired — idle too long or past its maximum lifetime —
   * frees its slot and meters the eviction (feature 071, ADR 0099). Used only at the expiry checks,
   * never for a broken connection or a close drain, which are not evictions.
   */
  private void evict(PooledConnection pooled) {
    if (registry != null) {
      registry.counter(EVICTIONS_METER, KIND_TAG, KIND).increment();
    }
    discard(pooled.physical);
  }

  /**
   * Returns a physical connection to the pool, or physically closes it when the pool has closed,
   * the connection has lived past its maximum lifetime, or the connection is no longer open. Called
   * by the logical connection's {@code close()}.
   */
  private void release(PooledConnection pooled) {
    if (closed.get()) {
      discard(pooled.physical);
      return;
    }
    if (isLifetimeExpired(pooled, nanoTime.getAsLong())) {
      // Lived too long: physically close it instead of returning it to the pool.
      evict(pooled);
      return;
    }
    try {
      if (pooled.physical.isClosed()) {
        physicalCount.decrementAndGet();
        return;
      }
    } catch (SQLException exception) {
      discard(pooled.physical);
      return;
    }
    pooled.idleSinceNanos = nanoTime.getAsLong();
    idle.offer(pooled);
    // Close raced with the return: take the connection back out and close it after all.
    if (closed.get() && idle.remove(pooled)) {
      discard(pooled.physical);
    }
  }

  /**
   * Wraps a physical connection in a logical one whose {@code close()} returns it to the pool
   * instead of closing it. Every other method delegates to the physical connection.
   */
  private Connection wrap(PooledConnection pooled) {
    AtomicBoolean returned = new AtomicBoolean();
    return (Connection)
        Proxy.newProxyInstance(
            getClass().getClassLoader(),
            new Class<?>[] {Connection.class},
            (proxy, method, args) -> {
              String name = method.getName();
              if (name.equals("close") && method.getParameterCount() == 0) {
                if (returned.compareAndSet(false, true)) {
                  release(pooled);
                }
                return null;
              }
              if (name.equals("isClosed") && method.getParameterCount() == 0) {
                return returned.get() || pooled.physical.isClosed();
              }
              try {
                return method.invoke(pooled.physical, args);
              } catch (InvocationTargetException exception) {
                throw exception.getTargetException();
              }
            });
  }

  private SQLException timeoutException() {
    if (registry != null) {
      // The pool was exhausted and no connection became available within the borrow time-out.
      registry.counter(EXHAUSTIONS_METER, KIND_TAG, KIND).increment();
    }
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
   * Closes the pool: every idle physical connection is physically closed — including ones that have
   * expired while idle — and connections still borrowed are physically closed when they are
   * returned. Borrowing after the close fails.
   */
  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      PooledConnection pooled;
      while ((pooled = idle.poll()) != null) {
        discard(pooled.physical);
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
