package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/**
 * Tests of the pool metrics (feature 071, ADR 0099) against H2 in-memory in PostgreSQL
 * compatibility mode: every successful borrow increments {@code spiegel.pool.borrows} and records
 * its acquisition time on {@code spiegel.pool.borrow.wait}, a borrow that times out on an exhausted
 * pool increments {@code spiegel.pool.exhaustions}, and a connection physically closed because it
 * was idle too long or past its maximum lifetime increments {@code spiegel.pool.evictions} — all
 * tagged {@code kind=postgresql}. Without a registry the pool behaves exactly as before. The ticker
 * is injected and advanced by hand, so no test sleeps.
 */
class PostgresqlConnectionPoolMetricsTest {

  private static final String URL = "jdbc:h2:mem:poolmetrics;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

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

  private static PostgresqlPoolOptions options(int maxSize, Duration borrowTimeout) {
    return new PostgresqlPoolOptions(
        maxSize,
        borrowTimeout,
        Duration.ofSeconds(5),
        Duration.ofMinutes(10),
        Duration.ofMinutes(30));
  }

  /** The count of the meter tagged {@code kind=postgresql}; zero when the meter is absent. */
  private static double count(MeterRegistry registry, String meter) {
    Counter counter = registry.find(meter).tag("kind", "postgresql").counter();
    return counter == null ? 0 : counter.count();
  }

  /** The sample count of the timer tagged {@code kind=postgresql}; zero when it is absent. */
  private static long timerCount(MeterRegistry registry, String meter) {
    Timer timer = registry.find(meter).tag("kind", "postgresql").timer();
    return timer == null ? 0 : timer.count();
  }

  private static void selectOne(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        var result = statement.executeQuery("SELECT 1")) {
      assertThat(result.next()).isTrue();
    }
  }

  @Test
  void successfulBorrowsAreCountedAndTimed() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    try (PostgresqlConnectionPool pool =
        new PostgresqlConnectionPool(
            URL, null, null, options(5, Duration.ofSeconds(5)), registry)) {
      for (int i = 0; i < 3; i++) {
        try (Connection connection = pool.borrow()) {
          selectOne(connection);
        }
      }
      assertThat(count(registry, PostgresqlConnectionPool.BORROWS_METER)).isEqualTo(3);
      assertThat(timerCount(registry, PostgresqlConnectionPool.BORROW_WAIT_METER)).isEqualTo(3);
      // No exhaustion and no eviction happened.
      assertThat(count(registry, PostgresqlConnectionPool.EXHAUSTIONS_METER)).isZero();
      assertThat(count(registry, PostgresqlConnectionPool.EVICTIONS_METER)).isZero();
    }
  }

  @Test
  void aBorrowThatTimesOutOnAnExhaustedPoolMetersTheExhaustion() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    try (PostgresqlConnectionPool pool =
        new PostgresqlConnectionPool(
            URL, null, null, options(1, Duration.ofMillis(300)), registry)) {
      Connection held = pool.borrow();
      assertThatThrownBy(pool::borrow).isInstanceOf(SQLException.class);
      assertThat(count(registry, PostgresqlConnectionPool.EXHAUSTIONS_METER)).isEqualTo(1);
      // Only the successful borrow is counted, never the failed one.
      assertThat(count(registry, PostgresqlConnectionPool.BORROWS_METER)).isEqualTo(1);
      held.close();
    }
  }

  @Test
  void aConnectionIdleTooLongMetersAnEvictionOnBorrow() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    FakeTicker ticker = new FakeTicker();
    PostgresqlPoolOptions options =
        new PostgresqlPoolOptions(
            5,
            Duration.ofSeconds(5),
            Duration.ofSeconds(5),
            Duration.ofMinutes(1),
            Duration.ofMinutes(30));
    try (PostgresqlConnectionPool pool =
        new PostgresqlConnectionPool(URL, null, null, options, ticker, registry)) {
      try (Connection first = pool.borrow()) {
        selectOne(first);
      }
      ticker.advance(Duration.ofSeconds(61));
      try (Connection second = pool.borrow()) {
        selectOne(second);
      }
      assertThat(count(registry, PostgresqlConnectionPool.EVICTIONS_METER)).isEqualTo(1);
      assertThat(count(registry, PostgresqlConnectionPool.BORROWS_METER)).isEqualTo(2);
    }
  }

  @Test
  void aConnectionPastItsMaximumLifetimeMetersAnEvictionOnReturn() throws SQLException {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    FakeTicker ticker = new FakeTicker();
    PostgresqlPoolOptions options =
        new PostgresqlPoolOptions(
            5,
            Duration.ofSeconds(5),
            Duration.ofSeconds(5),
            Duration.ofMinutes(30),
            Duration.ofMinutes(1));
    try (PostgresqlConnectionPool pool =
        new PostgresqlConnectionPool(URL, null, null, options, ticker, registry)) {
      Connection first = pool.borrow();
      ticker.advance(Duration.ofSeconds(61));
      first.close();
      assertThat(count(registry, PostgresqlConnectionPool.EVICTIONS_METER)).isEqualTo(1);
      assertThat(pool.idleCount()).isZero();
    }
  }

  @Test
  void withoutARegistryThePoolBehavesExactlyAsBefore() throws SQLException {
    // The public constructor without a registry meters nothing; borrowing, the exhaustion
    // time-out and closing are unchanged.
    try (PostgresqlConnectionPool pool =
        new PostgresqlConnectionPool(URL, null, null, options(1, Duration.ofMillis(300)))) {
      Connection held = pool.borrow();
      selectOne(held);
      // The single connection is held: a second borrow times out, exactly as without metrics.
      assertThatThrownBy(pool::borrow)
          .isInstanceOf(SQLException.class)
          .hasMessageContaining("borrow time-out");
      held.close();
      try (Connection connection = pool.borrow()) {
        selectOne(connection);
      }
      assertThat(pool.totalCreated()).isEqualTo(1);
    }
  }
}
