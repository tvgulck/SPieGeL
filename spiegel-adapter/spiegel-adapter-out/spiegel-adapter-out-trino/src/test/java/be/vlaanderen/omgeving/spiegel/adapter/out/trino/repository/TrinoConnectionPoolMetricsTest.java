package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/**
 * Tests of the pool metrics (feature 071, ADR 0099) against H2 in-memory: every successful borrow
 * increments {@code spiegel.pool.borrows} and records its acquisition time on {@code
 * spiegel.pool.borrow.wait}, a borrow that times out on an exhausted pool increments {@code
 * spiegel.pool.exhaustions}, and a connection physically closed because it was idle too long or
 * past its maximum lifetime increments {@code spiegel.pool.evictions} — all tagged {@code
 * kind=trino}. Without a registry the pool behaves exactly as before. The ticker is injected and
 * advanced by hand, so no test sleeps; the physical connections come from an injected {@link
 * TrinoConnectionPool.ConnectionProvider}.
 */
class TrinoConnectionPoolMetricsTest {

  private static final String URL = "jdbc:h2:mem:trinopoolmetrics;DB_CLOSE_DELAY=-1";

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

  /** Opens real H2 connections through the injected provider. */
  private static final class H2Provider implements TrinoConnectionPool.ConnectionProvider {
    private final String url;

    H2Provider(String url) {
      this.url = url;
    }

    @Override
    public Connection open() throws SQLException {
      return DriverManager.getConnection(url);
    }
  }

  private static TrinoPoolConfig config(int maximumPoolSize, Duration borrowTimeout) {
    return new TrinoPoolConfig(
        maximumPoolSize, borrowTimeout, Duration.ofMinutes(10), Duration.ofMinutes(30));
  }

  /** The count of the meter tagged {@code kind=trino}; zero when the meter is absent. */
  private static double count(MeterRegistry registry, String meter) {
    Counter counter = registry.find(meter).tag("kind", "trino").counter();
    return counter == null ? 0 : counter.count();
  }

  /** The sample count of the timer tagged {@code kind=trino}; zero when it is absent. */
  private static long timerCount(MeterRegistry registry, String meter) {
    Timer timer = registry.find(meter).tag("kind", "trino").timer();
    return timer == null ? 0 : timer.count();
  }

  private static void assertAnswersSelectOne(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet result = statement.executeQuery("SELECT 1")) {
      assertThat(result.next()).isTrue();
    }
  }

  @Test
  void successfulBorrowsAreCountedAndTimed() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            new H2Provider(URL), config(2, Duration.ofSeconds(1)), System::nanoTime, registry);
    for (int i = 0; i < 3; i++) {
      try (Connection connection = pool.getConnection()) {
        assertAnswersSelectOne(connection);
      }
    }
    assertThat(count(registry, TrinoConnectionPool.BORROWS_METER)).isEqualTo(3);
    assertThat(timerCount(registry, TrinoConnectionPool.BORROW_WAIT_METER)).isEqualTo(3);
    // No exhaustion and no eviction happened.
    assertThat(count(registry, TrinoConnectionPool.EXHAUSTIONS_METER)).isZero();
    assertThat(count(registry, TrinoConnectionPool.EVICTIONS_METER)).isZero();
    pool.close();
  }

  @Test
  void aBorrowThatTimesOutOnAnExhaustedPoolMetersTheExhaustion() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    TrinoConnectionPool pool =
        new TrinoConnectionPool(
            new H2Provider(URL), config(1, Duration.ofMillis(300)), System::nanoTime, registry);
    Connection held = pool.getConnection();
    assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);
    assertThat(count(registry, TrinoConnectionPool.EXHAUSTIONS_METER)).isEqualTo(1);
    // Only the successful borrow is counted, never the failed one.
    assertThat(count(registry, TrinoConnectionPool.BORROWS_METER)).isEqualTo(1);
    held.close();
    pool.close();
  }

  @Test
  void aConnectionIdleTooLongMetersAnEvictionOnBorrow() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    FakeTicker ticker = new FakeTicker();
    TrinoPoolConfig config =
        new TrinoPoolConfig(
            2, Duration.ofSeconds(1), Duration.ofMinutes(1), Duration.ofMinutes(30));
    TrinoConnectionPool pool =
        new TrinoConnectionPool(new H2Provider(URL), config, ticker, registry);
    try (Connection first = pool.getConnection()) {
      assertAnswersSelectOne(first);
    }
    ticker.advance(Duration.ofSeconds(61));
    try (Connection second = pool.getConnection()) {
      assertAnswersSelectOne(second);
    }
    assertThat(count(registry, TrinoConnectionPool.EVICTIONS_METER)).isEqualTo(1);
    assertThat(count(registry, TrinoConnectionPool.BORROWS_METER)).isEqualTo(2);
    pool.close();
  }

  @Test
  void aConnectionPastItsMaximumLifetimeMetersAnEvictionOnReturn() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    FakeTicker ticker = new FakeTicker();
    TrinoPoolConfig config =
        new TrinoPoolConfig(
            2, Duration.ofSeconds(1), Duration.ofMinutes(30), Duration.ofMinutes(1));
    TrinoConnectionPool pool =
        new TrinoConnectionPool(new H2Provider(URL), config, ticker, registry);
    Connection first = pool.getConnection();
    ticker.advance(Duration.ofSeconds(61));
    first.close();
    assertThat(count(registry, TrinoConnectionPool.EVICTIONS_METER)).isEqualTo(1);
    assertThat(pool.idleCount()).isZero();
    pool.close();
  }

  @Test
  void withoutARegistryThePoolBehavesExactlyAsBefore() throws SQLException {
    // The constructor without a registry meters nothing; borrowing, the exhaustion time-out and
    // closing are unchanged.
    TrinoConnectionPool pool =
        new TrinoConnectionPool(new H2Provider(URL), config(1, Duration.ofMillis(300)));
    Connection held = pool.getConnection();
    assertAnswersSelectOne(held);
    // The single connection is held: a second borrow times out, exactly as without metrics.
    assertThatThrownBy(pool::getConnection).isInstanceOf(SQLException.class);
    held.close();
    try (Connection connection = pool.getConnection()) {
      assertAnswersSelectOne(connection);
    }
    pool.close();
  }
}
