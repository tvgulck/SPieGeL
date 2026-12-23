package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/**
 * Tests of the pool's connection eviction (feature 070, ADR 0098) against H2 in-memory: a
 * connection idle too long or past its maximum lifetime is physically closed instead of returned to
 * the pool, a borrow never hands out an expired connection, the discard of a physically closed
 * connection on borrow still works, and closing stays leak-proof. The ticker is injected and
 * advanced by hand, so no test sleeps; the physical connections are counted and collected through
 * an injected {@link TrinoConnectionPool.ConnectionProvider}.
 */
class TrinoConnectionPoolEvictionTest {

  private static final String URL = "jdbc:h2:mem:trinopooleviction;DB_CLOSE_DELAY=-1";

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
   * Opens real H2 connections, counts them and collects the raw physical connections so a test can
   * assert that an evicted connection was really closed physically.
   */
  private static final class CountingProvider implements TrinoConnectionPool.ConnectionProvider {
    private final String url;
    final AtomicInteger opened = new AtomicInteger();
    final List<Connection> physicals = new CopyOnWriteArrayList<>();

    CountingProvider(String url) {
      this.url = url;
    }

    @Override
    public Connection open() throws SQLException {
      Connection raw = DriverManager.getConnection(url);
      opened.incrementAndGet();
      physicals.add(raw);
      return raw;
    }
  }

  private static TrinoPoolConfig config(Duration idleTimeout, Duration maxLifetime) {
    return new TrinoPoolConfig(2, Duration.ofSeconds(1), idleTimeout, maxLifetime);
  }

  private static void assertAnswersSelectOne(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("SELECT 1")) {
      assertThat(result.next()).isTrue();
    }
  }

  @Test
  void aConnectionIdleTooLongIsPhysicallyClosedAndNeverHandedOut() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider, config(Duration.ofMinutes(1), Duration.ofMinutes(30)), ticker);

    Connection first = pool.getConnection();
    first.close();
    assertThat(pool.idleCount()).isEqualTo(1);

    // The connection idles past the idle time-out: the next borrow must not hand it out but
    // physically close it and open a fresh one that answers queries.
    ticker.advance(Duration.ofSeconds(61));
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(provider.opened.get()).isEqualTo(2);
    assertThat(provider.physicals.get(0).isClosed()).isTrue();
    assertThat(pool.idleCount()).isEqualTo(1);
    assertThat(pool.borrowedCount()).isZero();

    pool.close();
    assertThat(provider.physicals.get(1).isClosed()).isTrue();
  }

  @Test
  void aConnectionPastItsMaximumLifetimeIsClosedOnReturnInsteadOfPooled() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider, config(Duration.ofMinutes(30), Duration.ofMinutes(1)), ticker);

    Connection first = pool.getConnection();

    // The connection lives past its maximum lifetime while borrowed: returning it physically
    // closes it instead of pooling it.
    ticker.advance(Duration.ofSeconds(61));
    first.close();

    assertThat(provider.physicals.get(0).isClosed()).isTrue();
    assertThat(pool.idleCount()).isZero();
    assertThat(pool.borrowedCount()).isZero();

    // The next borrow opens a fresh connection that answers queries.
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(provider.opened.get()).isEqualTo(2);
    pool.close();
  }

  @Test
  void aConnectionPastItsMaximumLifetimeIsNotHandedOutOnBorrow() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider, config(Duration.ofMinutes(30), Duration.ofMinutes(1)), ticker);

    Connection first = pool.getConnection();
    first.close();

    // Idle within the idle time-out but past its maximum lifetime: still expired.
    ticker.advance(Duration.ofSeconds(61));
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(provider.opened.get()).isEqualTo(2);
    assertThat(provider.physicals.get(0).isClosed()).isTrue();
    pool.close();
  }

  @Test
  void aConnectionWithinItsTimeoutsIsReused() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider, config(Duration.ofMinutes(10), Duration.ofMinutes(30)), ticker);

    Connection first = pool.getConnection();
    first.close();

    // Well within both time-outs: the same physical connection is handed out again.
    ticker.advance(Duration.ofMinutes(5));
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(provider.opened.get()).isEqualTo(1);
    assertThat(provider.physicals.get(0).isClosed()).isFalse();
    pool.close();
    assertThat(provider.physicals.get(0).isClosed()).isTrue();
  }

  @Test
  void aPhysicallyClosedConnectionIsStillDiscardedOnBorrow() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider, config(Duration.ofMinutes(10), Duration.ofMinutes(30)), ticker);

    Connection first = pool.getConnection();
    first.close();

    // The connection breaks underneath the pool while idle: the borrow still discards it instead
    // of handing it out, and opens a fresh one that answers queries.
    provider.physicals.get(0).close();
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(provider.opened.get()).isEqualTo(2);
    assertThat(pool.idleCount()).isEqualTo(1);
    pool.close();
  }

  @Test
  void closePhysicallyClosesExpiredIdleConnectionsAndRefusesBorrows() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider, config(Duration.ofMinutes(1), Duration.ofMinutes(30)), ticker);

    Connection first = pool.getConnection();
    Connection second = pool.getConnection();
    first.close();
    second.close();

    // Both idle connections expire; closing the pool still physically closes every one of them.
    ticker.advance(Duration.ofSeconds(61));
    pool.close();

    assertThat(provider.physicals.get(0).isClosed()).isTrue();
    assertThat(provider.physicals.get(1).isClosed()).isTrue();
    assertThat(pool.idleCount()).isZero();
    assertThat(pool.borrowedCount()).isZero();
    assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);
  }

  @Test
  void aBorrowedConnectionReturnedAfterCloseIsClosedOnceEvenWhenExpired() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    CountingProvider provider = new CountingProvider(URL);
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            provider, config(Duration.ofMinutes(30), Duration.ofMinutes(1)), ticker);

    Connection borrowed = pool.getConnection();

    // The pool closes while the connection is borrowed and past its maximum lifetime; the return
    // races the close. The connection is physically closed exactly once and nothing leaks.
    ticker.advance(Duration.ofSeconds(61));
    pool.close();
    borrowed.close();

    assertThat(provider.physicals.get(0).isClosed()).isTrue();
    assertThat(pool.idleCount()).isZero();
    assertThat(pool.borrowedCount()).isZero();
    borrowed.close(); // a second return is a no-op, not a second close
    assertThat(pool.borrowedCount()).isZero();
  }

  @Test
  void theDocumentedEvictionDefaultsAreApplied() {
    assertThat(TrinoPoolConfig.defaults().idleTimeout())
        .isEqualTo(TrinoPoolConfig.DEFAULT_IDLE_TIMEOUT)
        .isEqualTo(Duration.ofMinutes(10));
    assertThat(TrinoPoolConfig.defaults().maxLifetime())
        .isEqualTo(TrinoPoolConfig.DEFAULT_MAX_LIFETIME)
        .isEqualTo(Duration.ofMinutes(30));
  }

  @Test
  void thePreEvictionConstructorGainsTheDocumentedEvictionDefaults() {
    TrinoPoolConfig config = new TrinoPoolConfig(2, Duration.ofSeconds(1));
    assertThat(config.idleTimeout()).isEqualTo(Duration.ofMinutes(10));
    assertThat(config.maxLifetime()).isEqualTo(Duration.ofMinutes(30));
  }

  @Test
  void invalidEvictionConfigurationIsRefused() {
    assertThatThrownBy(
            () ->
                new TrinoPoolConfig(
                    1, Duration.ofSeconds(1), Duration.ZERO, Duration.ofMinutes(30)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new TrinoPoolConfig(
                    1, Duration.ofSeconds(1), Duration.ofMinutes(10), Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new TrinoPoolConfig(1, Duration.ofSeconds(1), null, Duration.ofMinutes(30)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new TrinoPoolConfig(1, Duration.ofSeconds(1), Duration.ofMinutes(10), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new TrinoPoolConfig(
                    1, Duration.ofSeconds(1), Duration.ofSeconds(-1), Duration.ofMinutes(30)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new TrinoPoolConfig(
                    1, Duration.ofSeconds(1), Duration.ofMinutes(10), Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
