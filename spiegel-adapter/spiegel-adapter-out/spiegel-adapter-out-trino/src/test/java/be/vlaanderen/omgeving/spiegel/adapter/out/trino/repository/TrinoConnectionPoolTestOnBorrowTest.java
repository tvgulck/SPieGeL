package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/**
 * Tests of the optional validation on borrow (feature 082, ADR 0110) against H2 in-memory: a
 * connection that fails the validation query is discarded on borrow and replaced by a fresh one, a
 * healthy connection is reused after passing validation, the discard leaks no pool slot, the
 * disabled setting behaves exactly as before, eviction still runs before validation, closing stays
 * leak-proof and the metrics are unchanged. The physical connections come from an injected {@link
 * TrinoConnectionPool.ConnectionProvider} that can break a connection underneath the pool — queries
 * fail while {@code isClosed()} still reports false, like a connection dropped by the coordinator —
 * and that counts the validation queries through the {@code setQueryTimeout} call only the pool's
 * validation makes.
 */
class TrinoConnectionPoolTestOnBorrowTest {

  private static final String URL = "jdbc:h2:mem:trinopooltestonborrow;DB_CLOSE_DELAY=-1";

  /** A manually advanced ticker standing in for {@link System#nanoTime()}. */
  private static final class FakeTicker implements LongSupplier {
    private final AtomicLong nanos = new AtomicLong();

    @Override
    public long getAsLong() {
      return nanos.get();
    }

    void advance(Duration duration) {
      nanos.addAndGet(duration.toNanos());
    }
  }

  /**
   * Opens real H2 connections, counts them and collects the raw physical connections. A connection
   * can be <em>broken</em> underneath the pool: its statements then fail on execution while {@code
   * isClosed()} still reports false — the signature of a connection dropped by the coordinator or a
   * network device. Validation queries are counted through {@code setQueryTimeout}, which only the
   * pool's validation calls.
   */
  private static final class BreakingProvider implements TrinoConnectionPool.ConnectionProvider {
    private final String url;
    final AtomicInteger opened = new AtomicInteger();
    final AtomicInteger closed = new AtomicInteger();
    final AtomicInteger validationQueries = new AtomicInteger();
    final List<Connection> physicals = new CopyOnWriteArrayList<>();
    final List<AtomicBoolean> broken = new CopyOnWriteArrayList<>();

    BreakingProvider(String url) {
      this.url = url;
    }

    void breakConnection(int index) {
      broken.get(index).set(true);
    }

    @Override
    public Connection open() throws SQLException {
      Connection raw = DriverManager.getConnection(url);
      opened.incrementAndGet();
      physicals.add(raw);
      AtomicBoolean brokenFlag = new AtomicBoolean();
      broken.add(brokenFlag);
      AtomicBoolean closedOnce = new AtomicBoolean();
      return (Connection)
          Proxy.newProxyInstance(
              Connection.class.getClassLoader(),
              new Class<?>[] {Connection.class},
              (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("close") && closedOnce.compareAndSet(false, true)) {
                  closed.incrementAndGet();
                }
                if (name.equals("createStatement")) {
                  return statementProxy((Statement) invoke(raw, method, args), brokenFlag);
                }
                return invoke(raw, method, args);
              });
    }

    private Statement statementProxy(Statement rawStatement, AtomicBoolean brokenFlag) {
      return (Statement)
          Proxy.newProxyInstance(
              Statement.class.getClassLoader(),
              new Class<?>[] {Statement.class},
              (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("setQueryTimeout")) {
                  // Only the pool's validation query sets a query timeout.
                  validationQueries.incrementAndGet();
                }
                if (brokenFlag.get()
                    && (name.equals("executeQuery")
                        || name.equals("execute")
                        || name.equals("executeUpdate"))) {
                  throw new SQLException("The connection was dropped by the coordinator.");
                }
                return invoke(rawStatement, method, args);
              });
    }

    private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
      try {
        return method.invoke(target, args);
      } catch (InvocationTargetException exception) {
        throw exception.getCause();
      }
    }
  }

  private static TrinoPoolConfig config(
      int maximumPoolSize, Duration borrowTimeout, boolean testOnBorrow) {
    return new TrinoPoolConfig(
        maximumPoolSize,
        borrowTimeout,
        Duration.ofMinutes(10),
        Duration.ofMinutes(30),
        testOnBorrow,
        Duration.ofSeconds(5));
  }

  private static TrinoPoolConfig configWithValidationTimeout(Duration validationTimeout) {
    return new TrinoPoolConfig(
        1,
        Duration.ofSeconds(1),
        Duration.ofMinutes(10),
        Duration.ofMinutes(30),
        true,
        validationTimeout);
  }

  /** The count of the meter tagged {@code kind=trino}; zero when the meter is absent. */
  private static double count(MeterRegistry registry, String meter) {
    Counter counter = registry.find(meter).tag("kind", "trino").counter();
    return counter == null ? 0 : counter.count();
  }

  private static void assertAnswersSelectOne(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("SELECT 1")) {
      assertThat(result.next()).isTrue();
    }
  }

  @Test
  void aConnectionThatFailsTheValidationQueryIsDiscardedOnBorrow() throws SQLException {
    BreakingProvider provider = new BreakingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, config(2, Duration.ofSeconds(1), true));

    Connection first = pool.getConnection();
    first.close();
    assertThat(pool.idleCount()).isEqualTo(1);
    assertThat(provider.validationQueries.get()).isZero(); // a fresh connection is not validated

    // The connection is dropped underneath the pool while idle: queries fail, isClosed is false.
    provider.breakConnection(0);

    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second); // the fresh replacement answers queries
    }
    assertThat(provider.validationQueries.get()).isEqualTo(1); // the broken one failed validation
    assertThat(provider.opened.get()).isEqualTo(2); // discarded and replaced
    assertThat(provider.physicals.get(0).isClosed()).isTrue(); // physically closed on discard
    assertThat(pool.idleCount()).isEqualTo(1);
    assertThat(pool.borrowedCount()).isZero();

    pool.close();
    assertThat(provider.closed.get()).isEqualTo(2);
  }

  @Test
  void aHealthyConnectionIsReusedAfterPassingValidation() throws SQLException {
    BreakingProvider provider = new BreakingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, config(2, Duration.ofSeconds(1), true));

    try (Connection first = pool.getConnection()) {
      assertAnswersSelectOne(first);
    }
    assertThat(provider.validationQueries.get()).isZero(); // fresh: handed out unvalidated

    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(provider.opened.get()).isEqualTo(1); // the same physical connection was reused
    assertThat(provider.validationQueries.get()).isEqualTo(1); // validated on borrow

    try (Connection third = pool.getConnection()) {
      assertAnswersSelectOne(third);
    }
    assertThat(provider.opened.get()).isEqualTo(1);
    assertThat(provider.validationQueries.get()).isEqualTo(2);

    pool.close();
    assertThat(provider.closed.get()).isEqualTo(1);
  }

  @Test
  void aValidationFailureLeaksNoPoolSlot() throws SQLException {
    BreakingProvider provider = new BreakingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, config(1, Duration.ofMillis(300), true));

    Connection first = pool.getConnection();
    first.close();
    provider.breakConnection(0);

    // The pool has size 1: if discarding the broken connection had leaked its slot, this borrow
    // would time out on the exhausted pool instead of opening a fresh connection.
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
      assertThat(pool.borrowedCount()).isEqualTo(1);
      assertThat(pool.idleCount()).isZero();
    }
    assertThat(provider.opened.get()).isEqualTo(2);
    assertThat(pool.idleCount()).isEqualTo(1);
    assertThat(pool.borrowedCount()).isZero();

    // The exhaustion behaviour is intact with validation enabled: holding the only connection, a
    // borrow still fails within the borrow timeout.
    Connection held = pool.getConnection();
    assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);
    held.close();

    pool.close();
    assertThat(provider.closed.get()).isEqualTo(2);
  }

  @Test
  void validationDisabledBehavesExactlyAsBefore() throws SQLException {
    BreakingProvider provider = new BreakingProvider(URL);
    // The four-argument constructor — the arity the bootstrap's trino-pool mapping calls — keeps
    // validation off, so this is exactly the pre-feature configuration.
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider,
            new TrinoPoolConfig(
                2, Duration.ofSeconds(1), Duration.ofMinutes(10), Duration.ofMinutes(30)));

    Connection first = pool.getConnection();
    first.close();
    provider.breakConnection(0);

    // Exactly as before feature 082: usability is isClosed only, so the dropped connection is
    // handed out, no validation query runs, and the failure surfaces mid-query to the caller.
    try (Connection second = pool.getConnection()) {
      assertThat(provider.opened.get()).isEqualTo(1);
      assertThatThrownBy(() -> assertAnswersSelectOne(second)).isInstanceOf(SQLException.class);
    }
    assertThat(provider.validationQueries.get()).isZero();
    assertThat(provider.opened.get()).isEqualTo(1);
    // The connection that failed mid-query is returned as-is, like before the feature.
    assertThat(pool.idleCount()).isEqualTo(1);
    pool.close();
  }

  @Test
  void anExpiredConnectionIsEvictedBeforeAnyValidationQuery() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    BreakingProvider provider = new BreakingProvider(URL);
    TrinoPoolConfig config =
        new TrinoPoolConfig(
            2,
            Duration.ofSeconds(1),
            Duration.ofMinutes(1),
            Duration.ofMinutes(30),
            true,
            Duration.ofSeconds(5));
    TrinoConnectionPool pool = new TrinoConnectionPool(provider, config, ticker);

    Connection first = pool.getConnection();
    first.close();
    ticker.advance(Duration.ofSeconds(61)); // idle past the idle timeout

    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(provider.opened.get()).isEqualTo(2);
    assertThat(provider.physicals.get(0).isClosed()).isTrue(); // evicted, not validated
    assertThat(provider.validationQueries.get()).isZero(); // the cheap expiry check runs first
    pool.close();
  }

  @Test
  void closingThePoolDrainsIdleConnectionsWithoutValidatingThem() throws SQLException {
    BreakingProvider provider = new BreakingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(provider, config(2, Duration.ofSeconds(1), true));

    Connection first = pool.getConnection();
    Connection second = pool.getConnection();
    first.close();
    second.close();
    assertThat(provider.validationQueries.get()).isZero();

    pool.close();
    assertThat(provider.validationQueries.get()).isZero(); // close drains without a round trip
    assertThat(provider.physicals.get(0).isClosed()).isTrue();
    assertThat(provider.physicals.get(1).isClosed()).isTrue();
    assertThat(pool.idleCount()).isZero();
    assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);
  }

  @Test
  void aBorrowThatDiscardsABrokenConnectionStillMetersOneSuccessfulBorrow() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    BreakingProvider provider = new BreakingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider, config(1, Duration.ofSeconds(1), true), System::nanoTime, registry);

    Connection first = pool.getConnection();
    first.close();
    provider.breakConnection(0);
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }

    assertThat(count(registry, TrinoConnectionPool.BORROWS_METER)).isEqualTo(2);
    // A validation discard is a broken-connection discard, deliberately not an eviction.
    assertThat(count(registry, TrinoConnectionPool.EVICTIONS_METER)).isZero();
    assertThat(count(registry, TrinoConnectionPool.EXHAUSTIONS_METER)).isZero();
    pool.close();
  }

  @Test
  void theDocumentedDefaultsKeepValidationOff() {
    assertThat(TrinoPoolConfig.defaults().testOnBorrow())
        .isEqualTo(TrinoPoolConfig.DEFAULT_TEST_ON_BORROW)
        .isFalse();
    assertThat(TrinoPoolConfig.defaults().validationTimeout())
        .isEqualTo(TrinoPoolConfig.DEFAULT_VALIDATION_TIMEOUT)
        .isEqualTo(Duration.ofSeconds(5));
  }

  @Test
  void thePreFeatureConstructorsKeepValidationOffWithTheDocumentedDefaults() {
    TrinoPoolConfig twoArg = new TrinoPoolConfig(2, Duration.ofSeconds(1));
    assertThat(twoArg.testOnBorrow()).isFalse();
    assertThat(twoArg.validationTimeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(twoArg.idleTimeout()).isEqualTo(Duration.ofMinutes(10));
    assertThat(twoArg.maxLifetime()).isEqualTo(Duration.ofMinutes(30));

    // The four-argument arity the bootstrap's trino-pool mapping calls.
    TrinoPoolConfig fourArg =
        new TrinoPoolConfig(2, Duration.ofSeconds(1), Duration.ofMinutes(2), Duration.ofMinutes(3));
    assertThat(fourArg.testOnBorrow()).isFalse();
    assertThat(fourArg.validationTimeout()).isEqualTo(Duration.ofSeconds(5));
    assertThat(fourArg.idleTimeout()).isEqualTo(Duration.ofMinutes(2));
    assertThat(fourArg.maxLifetime()).isEqualTo(Duration.ofMinutes(3));
  }

  @Test
  void anInvalidValidationTimeoutIsRefused() {
    assertThatThrownBy(() -> configWithValidationTimeout(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> configWithValidationTimeout(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> configWithValidationTimeout(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theValidationTimeoutSecondsRoundsUpAndIsAtLeastOne() {
    assertThat(configWithValidationTimeout(Duration.ofSeconds(5)).validationTimeoutSeconds())
        .isEqualTo(5);
    assertThat(configWithValidationTimeout(Duration.ofMillis(1500)).validationTimeoutSeconds())
        .isEqualTo(2);
    assertThat(configWithValidationTimeout(Duration.ofMillis(1)).validationTimeoutSeconds())
        .isEqualTo(1);
  }
}
