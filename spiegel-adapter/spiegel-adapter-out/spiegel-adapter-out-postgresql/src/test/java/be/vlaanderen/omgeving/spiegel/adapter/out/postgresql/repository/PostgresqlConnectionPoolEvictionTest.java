package be.vlaanderen.omgeving.spiegel.adapter.out.postgresql.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.jupiter.api.Test;

/**
 * Tests of the pool's connection eviction (feature 070, ADR 0098) against H2 in-memory in
 * PostgreSQL compatibility mode: a connection idle too long or past its maximum lifetime is
 * physically closed instead of returned to the pool, a borrow never hands out an expired
 * connection, validation on borrow still works, and closing stays leak-proof. The ticker is
 * injected and advanced by hand, so no test sleeps.
 */
class PostgresqlConnectionPoolEvictionTest {

  private static final String URL = "jdbc:h2:mem:pooleviction;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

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

  private static PostgresqlPoolOptions options(Duration idleTimeout, Duration maxLifetime) {
    return new PostgresqlPoolOptions(
        5, Duration.ofSeconds(5), Duration.ofSeconds(5), idleTimeout, maxLifetime);
  }

  private static PostgresqlConnectionPool pool(PostgresqlPoolOptions options, FakeTicker ticker) {
    return new PostgresqlConnectionPool(URL, null, null, options, ticker);
  }

  private static void selectOne(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        var result = statement.executeQuery("SELECT 1")) {
      assertThat(result.next()).isTrue();
      assertThat(result.getInt(1)).isEqualTo(1);
    }
  }

  @Test
  void aConnectionIdleTooLongIsPhysicallyClosedAndNeverHandedOut() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    try (PostgresqlConnectionPool pool =
        pool(options(Duration.ofMinutes(1), Duration.ofMinutes(30)), ticker)) {
      Connection first = pool.borrow();
      // H2's unwrap returns the physical connection itself; the proxy delegates the call.
      Connection physical = first.unwrap(Connection.class);
      first.close();
      assertThat(pool.idleCount()).isEqualTo(1);

      // The connection idles past the idle time-out: the next borrow must not hand it out but
      // physically close it and open a fresh one that answers queries.
      ticker.advance(Duration.ofSeconds(61));
      try (Connection second = pool.borrow()) {
        selectOne(second);
        assertThat(second.unwrap(Connection.class)).isNotSameAs(physical);
      }
      assertThat(physical.isClosed()).isTrue();
      assertThat(pool.totalCreated()).isEqualTo(2);
      assertThat(pool.physicalCount()).isEqualTo(1);
      assertThat(pool.idleCount()).isEqualTo(1);
    }
  }

  @Test
  void aConnectionPastItsMaximumLifetimeIsClosedOnReturnInsteadOfPooled() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    try (PostgresqlConnectionPool pool =
        pool(options(Duration.ofMinutes(30), Duration.ofMinutes(1)), ticker)) {
      Connection first = pool.borrow();
      Connection physical = first.unwrap(Connection.class);

      // The connection lives past its maximum lifetime while borrowed: returning it physically
      // closes it instead of pooling it.
      ticker.advance(Duration.ofSeconds(61));
      first.close();

      assertThat(physical.isClosed()).isTrue();
      assertThat(pool.idleCount()).isZero();
      assertThat(pool.physicalCount()).isZero();

      // The next borrow opens a fresh connection that answers queries.
      try (Connection second = pool.borrow()) {
        selectOne(second);
      }
      assertThat(pool.totalCreated()).isEqualTo(2);
      assertThat(pool.physicalCount()).isEqualTo(1);
    }
  }

  @Test
  void aConnectionPastItsMaximumLifetimeIsNotHandedOutOnBorrow() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    try (PostgresqlConnectionPool pool =
        pool(options(Duration.ofMinutes(30), Duration.ofMinutes(1)), ticker)) {
      Connection first = pool.borrow();
      Connection physical = first.unwrap(Connection.class);
      first.close();

      // Idle within the idle time-out but past its maximum lifetime: still expired.
      ticker.advance(Duration.ofSeconds(61));
      try (Connection second = pool.borrow()) {
        selectOne(second);
        assertThat(second.unwrap(Connection.class)).isNotSameAs(physical);
      }
      assertThat(physical.isClosed()).isTrue();
      assertThat(pool.totalCreated()).isEqualTo(2);
    }
  }

  @Test
  void aConnectionWithinItsTimeoutsIsReused() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    try (PostgresqlConnectionPool pool =
        pool(options(Duration.ofMinutes(10), Duration.ofMinutes(30)), ticker)) {
      Connection first = pool.borrow();
      Connection physical = first.unwrap(Connection.class);
      first.close();

      // Well within both time-outs: the same physical connection is handed out again.
      ticker.advance(Duration.ofMinutes(5));
      try (Connection second = pool.borrow()) {
        selectOne(second);
        assertThat(second.unwrap(Connection.class)).isSameAs(physical);
      }
      assertThat(pool.totalCreated()).isEqualTo(1);
      assertThat(physical.isClosed()).isFalse();
    }
  }

  @Test
  void validationOnBorrowStillDiscardsABrokenConnection() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    try (PostgresqlConnectionPool pool =
        pool(options(Duration.ofMinutes(10), Duration.ofMinutes(30)), ticker)) {
      Connection first = pool.borrow();
      Connection physical = first.unwrap(Connection.class);
      first.close();

      // The database side closes the pooled connection behind the pool's back: the validation on
      // borrow still discards it and replaces it with a fresh one.
      physical.close();
      try (Connection second = pool.borrow()) {
        selectOne(second);
      }
      assertThat(pool.totalCreated()).isEqualTo(2);
      assertThat(pool.physicalCount()).isEqualTo(1);
    }
  }

  @Test
  void closePhysicallyClosesExpiredIdleConnectionsAndRefusesBorrows() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    PostgresqlConnectionPool pool =
        pool(options(Duration.ofMinutes(1), Duration.ofMinutes(30)), ticker);
    Connection first = pool.borrow();
    Connection second = pool.borrow();
    Connection physicalFirst = first.unwrap(Connection.class);
    Connection physicalSecond = second.unwrap(Connection.class);
    first.close();
    second.close();

    // Both idle connections expire; closing the pool still physically closes every one of them.
    ticker.advance(Duration.ofSeconds(61));
    pool.close();

    assertThat(physicalFirst.isClosed()).isTrue();
    assertThat(physicalSecond.isClosed()).isTrue();
    assertThat(pool.physicalCount()).isZero();
    assertThat(pool.idleCount()).isZero();
    assertThatThrownBy(pool::borrow).isInstanceOf(SQLException.class);
  }

  @Test
  void aBorrowedConnectionReturnedAfterCloseIsClosedOnceEvenWhenExpired() throws SQLException {
    FakeTicker ticker = new FakeTicker();
    PostgresqlConnectionPool pool =
        pool(options(Duration.ofMinutes(30), Duration.ofMinutes(1)), ticker);
    Connection borrowed = pool.borrow();
    Connection physical = borrowed.unwrap(Connection.class);

    // The pool closes while the connection is borrowed and past its maximum lifetime; the return
    // races the close. The connection is physically closed exactly once and nothing leaks.
    ticker.advance(Duration.ofSeconds(61));
    pool.close();
    borrowed.close();

    assertThat(physical.isClosed()).isTrue();
    assertThat(pool.physicalCount()).isZero();
    assertThat(pool.idleCount()).isZero();
    borrowed.close(); // a second return is a no-op, not a second close
    assertThat(pool.physicalCount()).isZero();
  }

  @Test
  void theDocumentedEvictionDefaultsAreApplied() {
    PostgresqlPoolOptions defaults = PostgresqlPoolOptions.defaults();
    assertThat(defaults.idleTimeout()).isEqualTo(Duration.ofMinutes(10));
    assertThat(defaults.maxLifetime()).isEqualTo(Duration.ofMinutes(30));
  }

  @Test
  void thePreEvictionConstructorGainsTheDocumentedEvictionDefaults() {
    PostgresqlPoolOptions options =
        new PostgresqlPoolOptions(2, Duration.ofSeconds(5), Duration.ofSeconds(5));
    assertThat(options.idleTimeout()).isEqualTo(Duration.ofMinutes(10));
    assertThat(options.maxLifetime()).isEqualTo(Duration.ofMinutes(30));
  }

  @Test
  void invalidEvictionOptionsAreRejected() {
    assertThatThrownBy(
            () ->
                new PostgresqlPoolOptions(
                    1,
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5),
                    Duration.ZERO,
                    Duration.ofMinutes(30)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new PostgresqlPoolOptions(
                    1,
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5),
                    Duration.ofMinutes(10),
                    Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new PostgresqlPoolOptions(
                    1, Duration.ofSeconds(5), Duration.ofSeconds(5), null, Duration.ofMinutes(30)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new PostgresqlPoolOptions(
                    1, Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofMinutes(10), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new PostgresqlPoolOptions(
                    1,
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(-1),
                    Duration.ofMinutes(30)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new PostgresqlPoolOptions(
                    1,
                    Duration.ofSeconds(5),
                    Duration.ofSeconds(5),
                    Duration.ofMinutes(10),
                    Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
