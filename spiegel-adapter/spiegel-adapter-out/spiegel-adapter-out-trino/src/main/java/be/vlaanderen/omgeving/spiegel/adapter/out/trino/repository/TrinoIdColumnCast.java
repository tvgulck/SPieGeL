package be.vlaanderen.omgeving.spiegel.adapter.out.trino.repository;

/**
 * A mapping-declared explicit cast for one id column of the lookup (feature 076, ADR 0104): the
 * adapter's own configuration type (ADR 0028, decision 4), so the adapter never depends on the
 * bootstrap's configuration records.
 *
 * <p>Phase 1 of the Trino source (ADR 0076) binds every placeholder value with {@code setString} (a
 * varchar parameter), and Trino — unlike PostgreSQL — does not implicitly compare a numeric column
 * to a varchar parameter. A numeric id column therefore declares its SQL type here, and the
 * repository generates the explicit cast in the lookup SQL, so the id no longer has to be
 * string-comparable. Since feature 097 (ADR 0125) the same declaration covers the temporal and uuid
 * id columns ({@code date}, {@code time}, {@code uuid}).
 *
 * @param column the id column the cast applies to: one of the {@code {column}} placeholders of the
 *     subject-template, not an arbitrary mapped column
 * @param type the SQL type name to cast the placeholder value to, e.g. {@code bigint}, {@code
 *     integer}, {@code decimal(10,2)}, {@code date}, {@code time} or {@code uuid}; a single word
 *     with an optional parenthesised list of numeric parameters — validated at construction and
 *     inlined into the SQL only after that validation (trusted configuration, no injection)
 */
public record TrinoIdColumnCast(String column, String type) {}
