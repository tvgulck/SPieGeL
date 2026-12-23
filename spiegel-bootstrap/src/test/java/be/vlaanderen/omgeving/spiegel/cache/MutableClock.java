package be.vlaanderen.omgeving.spiegel.cache;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * A manual {@link Clock} for tests of the background cache refresh (feature 048, ADR 0075): time
 * only moves when the test advances it, so no test ever waits.
 */
final class MutableClock extends Clock {

  private long millis;

  MutableClock() {
    this(0);
  }

  MutableClock(long startMillis) {
    this.millis = startMillis;
  }

  /** Advances the clock by the given number of seconds. */
  void advanceSeconds(long seconds) {
    millis += seconds * 1000;
  }

  /** Advances the clock by the given number of milliseconds (feature 056: sub-second backoff). */
  void advanceMillis(long deltaMillis) {
    millis += deltaMillis;
  }

  @Override
  public ZoneId getZone() {
    return ZoneOffset.UTC;
  }

  @Override
  public Clock withZone(ZoneId zone) {
    return this;
  }

  @Override
  public Instant instant() {
    return Instant.ofEpochMilli(millis);
  }

  @Override
  public long millis() {
    return millis;
  }
}
