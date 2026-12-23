/**
 * The reading semantics the mirror file adapters (CSV, JSON) genuinely share, extracted from their
 * duplicated mechanism code by feature 086 (ADR 0114): the resolution of a source location and its
 * {@code classpath:} handling ({@link SourceLocations}), the spooling of a large {@code classpath:}
 * resource ({@link ClasspathSpool}), temporary-file hygiene ({@link TempFiles}), the reload policy
 * ({@link SourceReload}), the shared error contract ({@link SourceValidation}), subject-template
 * rendering ({@link SubjectTemplates}) and the settings-resolution chain ({@link
 * SettingsResolution}).
 *
 * <p>The module carries mechanism only. The deliberate per-format policies — the threshold units
 * (rows vs bytes), the query mechanism (re-streaming vs byte-offset seeks), the classpath query
 * mechanism, the settings each adapter resolves and the table accessor polarity — stay in the
 * adapters, documented in ADR 0103 and ADR 0114.
 */
package be.vlaanderen.omgeving.spiegel.filereader;
