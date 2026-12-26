package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.EndpointConfiguration;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import be.vlaanderen.omgeving.spiegel.application.port.out.DescriptionCache;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;

/**
 * AC-2.5 (spec 094, ADR 0122, decision 9, as amended by the product owner): ONLY the explicit
 * cross-domain component of the label sources ({@link
 * TenantConfiguration.LabelSources#crossDomainFiles()}) joins the configuration version, so a
 * refresh of a cross-domain extract at a NEW application start changes the version and the entity
 * tags computed from it (ADR 0020). Vocabulary extracts never join the version, and tenants without
 * cross-domain extracts keep their exact legacy version, tags, cache keys and pages (AC-3.1).
 *
 * <p>These are <strong>computation-level</strong> tests of the version/tag mechanics at one fixed
 * boot id: they pin how the snapshot, the configuration version and the tag are derived from the
 * extract bytes. They deliberately make <strong>no</strong> revalidation claim through {@link
 * EntityTags#matches} self-comparisons — the request-level revalidation evidence (real {@code
 * DocumentEndpointHandler} and {@code DatasetDescriptionHandler} requests) lives in {@link
 * CrossDomainHandlerTagTest}, the pristine-HEAD known-answer pins in {@link
 * LegacyByteCompatibilityTest}, and the real two-process restart evidence (fresh JVMs, real {@code
 * InMemoryDescriptionCache}, real Spring binding) in the bootstrap module's {@code
 * CrossDomainRestartTest}.
 *
 * <p>The refresh contract is restart-only (a new <strong>process JVM</strong>, not a same-JVM live
 * reload and not an application-context restart): the snapshot holds no static snapshot cache and
 * never reloads within a boot. Note {@link VocabularyLabels} keeps its own static label cache, so
 * refreshed <em>labels</em> are only visible in a fresh JVM — which is exactly why the
 * label-refresh evidence is a two-process test, not an in-JVM one.
 *
 * <p>Probe extracts are written to a per-test temporary directory (never a shared fixed path, so
 * parallel runners cannot collide) and read through a fresh {@link URLClassLoader} over that
 * directory per snapshot construction, modelling an atomic artefact replacement delivered at a new
 * application start.
 */
class EntityTagsConfigurationVersionTest {

  private static final String BOOT = "test-boot";
  private static final MediaType TURTLE = MediaType.parseMediaType("text/turtle");
  private static final DescriptionCache.CacheKey KEY =
      new DescriptionCache.CacheKey(
          "example",
          "example:/doc/{concept}/{id}",
          "https://data.example.org",
          "/id/organisatie",
          "42",
          "default",
          "public");

  /** The reviewed vocabulary extract, also consumed by {@link VocabularyLabelsIntegrationTest}. */
  private static final String VOCABULARY = "vocabularies/test-vocabulary.ttl";

  private static final String MISSING = "cross-domain/ac25-definitely-missing.ttl";

  private static final EndpointConfiguration ENDPOINT =
      new EndpointConfiguration(
          EndpointConfiguration.Kind.DOCUMENT,
          "/doc/{concept}/{id}",
          null,
          0,
          "{base}/id/{concept}/{id}");

  private static final String CONTENT_A =
      "<https://example.org/a>" + " <http://www.w3.org/2000/01/rdf-schema#label> \"A\"@nl .\n";

  private static final String CONTENT_B =
      "<https://example.org/b>" + " <http://www.w3.org/2000/01/rdf-schema#label> \"B\"@nl .\n";

  /** The well-known SHA-256 of the ASCII bytes {@code abc} (FIPS 180-4 example). */
  private static final String SHA256_OF_ABC =
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

  /**
   * The pristine-HEAD configuration version of the fixed legacy tenant (id {@code example}, the
   * single document endpoint {@link #ENDPOINT}, no cross-domain extracts), captured on pristine
   * HEAD at a fixed boot id and reproduced byte for byte by the patched code — see {@link
   * LegacyByteCompatibilityTest}.
   */
  private static final String PRISTINE_LEGACY_CONFIG_VERSION = "0e2cdab1b1b503ec";

  @TempDir Path dir;

  private static TenantConfiguration tenant(TenantConfiguration.LabelSources labelSources) {
    return new TenantConfiguration(
        "example",
        URI.create("https://data.example.org"),
        "data.example.org",
        null,
        List.of(ENDPOINT),
        null,
        List.of(),
        List.of(),
        TenantConfiguration.DEFAULT_PAGE_SIZE,
        Map.of(),
        List.of("nl", "en"),
        labelSources);
  }

  /** A fresh loader over the isolated probe directory, delegating to the test classpath. */
  private URLClassLoader loaderOver(Path probeDir) throws IOException {
    return new URLClassLoader(new URL[] {probeDir.toUri().toURL()}, getClass().getClassLoader());
  }

  private static void writeProbe(Path dir, String resource, String content) throws IOException {
    Path file = dir.resolve(resource);
    Files.createDirectories(file.getParent());
    Files.writeString(file, content, StandardCharsets.UTF_8);
  }

  private static String versionOf(TenantConfiguration.LabelSources sources, ClassLoader loader) {
    TenantConfiguration tenant = tenant(sources);
    return EntityTags.configurationVersion(tenant, CrossDomainExtractSnapshot.of(sources, loader));
  }

  private static String tagOf(TenantConfiguration.LabelSources sources, ClassLoader loader) {
    TenantConfiguration tenant = tenant(sources);
    return new EntityTags(BOOT, tenant, CrossDomainExtractSnapshot.of(sources, loader))
        .weakTag(KEY, TURTLE);
  }

  @Test
  void crossDomainExtractsJoinTheConfigurationVersionInConfiguredOrder() throws Exception {
    // AC-2.5: the explicit cross-domain component joins the version, in configured order — the
    // order decides label priority (ADR 0122, decision 1), so it is not sorted away.
    writeProbe(dir, "cross-domain/a.ttl", CONTENT_A);
    writeProbe(dir, "cross-domain/b.ttl", CONTENT_B);
    try (URLClassLoader loader = loaderOver(dir)) {
      String none = versionOf(TenantConfiguration.LabelSources.EMPTY, loader);
      String crossA =
          versionOf(
              new TenantConfiguration.LabelSources(List.of(), List.of("cross-domain/a.ttl")),
              loader);
      String crossAB =
          versionOf(
              new TenantConfiguration.LabelSources(
                  List.of(), List.of("cross-domain/a.ttl", "cross-domain/b.ttl")),
              loader);
      String crossBA =
          versionOf(
              new TenantConfiguration.LabelSources(
                  List.of(), List.of("cross-domain/b.ttl", "cross-domain/a.ttl")),
              loader);
      String vocabularyAndCross =
          versionOf(
              new TenantConfiguration.LabelSources(
                  List.of(VOCABULARY), List.of("cross-domain/a.ttl")),
              loader);

      assertThat(crossA).isNotEqualTo(none);
      assertThat(crossAB).isNotEqualTo(none);
      assertThat(crossAB).isNotEqualTo(crossA);
      assertThat(crossBA).isNotEqualTo(crossAB);
      // AC-3.1 control: adding vocabulary extracts next to the SAME cross-domain extract does not
      // move the version — only the cross-domain component does.
      assertThat(vocabularyAndCross).isEqualTo(crossA);
      assertThat(vocabularyAndCross).isNotEqualTo(none);
    }
  }

  @Test
  void vocabularyOnlyAndNoSourceTenantsKeepTheLegacyVersionByteForByte() throws Exception {
    // AC-3.1 control: vocabulary extracts never join the version, and a tenant without
    // cross-domain extracts keeps the exact canonical string of before this change — tenant id,
    // then each endpoint. The expected value is BOTH recomputed here independently from the
    // documented legacy format (the first 16 hex characters of the SHA-256 of the canonical string,
    // NUL-terminated like every hashed part) AND pinned to the pristine-HEAD known answer captured
    // at a fixed boot id (LegacyByteCompatibilityTest), so the legacy branch cannot drift.
    String canonical = "example" + "|" + ENDPOINT;
    String legacy =
        HexFormat.of()
            .formatHex(
                MessageDigest.getInstance("SHA-256")
                    .digest((canonical + "\u0000").getBytes(StandardCharsets.UTF_8)))
            .substring(0, 16);
    // Sanity: the independently recomputed legacy value is the pristine-HEAD known answer.
    assertThat(legacy).isEqualTo(PRISTINE_LEGACY_CONFIG_VERSION);
    try (URLClassLoader loader = loaderOver(dir)) {
      String noSources = versionOf(TenantConfiguration.LabelSources.EMPTY, loader);
      String vocabularyOnly =
          versionOf(new TenantConfiguration.LabelSources(List.of(VOCABULARY)), loader);
      String explicitEmptyCrossDomain =
          versionOf(new TenantConfiguration.LabelSources(List.of(VOCABULARY), List.of()), loader);

      assertThat(noSources).isEqualTo(PRISTINE_LEGACY_CONFIG_VERSION);
      assertThat(vocabularyOnly).isEqualTo(PRISTINE_LEGACY_CONFIG_VERSION);
      assertThat(explicitEmptyCrossDomain).isEqualTo(PRISTINE_LEGACY_CONFIG_VERSION);
    }
  }

  @Test
  void theComputedTagCoversOnlyTheCrossDomainComponent() throws Exception {
    // Computation-level control (NOT a revalidation claim): the tag derived from the cache key
    // covers the cross-domain extracts through the configuration version, while a vocabulary-only
    // tenant computes exactly the same tag as a tenant without any label sources. Request-level
    // revalidation with real handlers is in CrossDomainHandlerTagTest.
    writeProbe(dir, "cross-domain/a.ttl", CONTENT_A);
    try (URLClassLoader loader = loaderOver(dir)) {
      String noSources = tagOf(TenantConfiguration.LabelSources.EMPTY, loader);
      String vocabularyOnly =
          tagOf(new TenantConfiguration.LabelSources(List.of(VOCABULARY)), loader);
      String crossDomain =
          tagOf(
              new TenantConfiguration.LabelSources(List.of(), List.of("cross-domain/a.ttl")),
              loader);

      assertThat(vocabularyOnly).isEqualTo(noSources);
      assertThat(crossDomain).isNotEqualTo(noSources);
    }
  }

  @Test
  void knownAnswerSha256PinsRawByteHashing() throws Exception {
    // Review correction: a known-answer test pins that the snapshot hashes the RAW bytes of the
    // extract with SHA-256 — here the FIPS 180-4 known answer for the ASCII bytes "abc".
    writeProbe(dir, "cross-domain/known.ttl", "abc");
    try (URLClassLoader loader = loaderOver(dir)) {
      CrossDomainExtractSnapshot snapshot =
          CrossDomainExtractSnapshot.of(
              new TenantConfiguration.LabelSources(List.of(), List.of("cross-domain/known.ttl")),
              loader);

      assertThat(snapshot.entries()).hasSize(1);
      assertThat(snapshot.entries().get(0).path()).isEqualTo("cross-domain/known.ttl");
      assertThat(snapshot.entries().get(0).sha256()).isEqualTo(SHA256_OF_ABC);
      assertThat(snapshot.material())
          .isEqualTo("cross-domain-extract:cross-domain/known.ttl=" + SHA256_OF_ABC);
    }
  }

  @Test
  void commentOnlyAndWhitespaceOnlyMutationsAtTheSamePathMoveTheVersion() throws Exception {
    // Review correction: the SAME resource path is overwritten between snapshot constructions, so
    // only the BYTES move — differing paths alone must not (and cannot) pass this test. Each
    // construction reads through a fresh loader, modelling an atomic artefact replacement delivered
    // at a new application start. Raw-byte hashing means even a comment-only or whitespace-only
    // change moves the content hash and therefore the configuration version — conservative,
    // deterministic, and exactly what "a refresh changes the configuration version" requires.
    String path = "cross-domain/extract.ttl";
    TenantConfiguration.LabelSources sources =
        new TenantConfiguration.LabelSources(List.of(), List.of(path));

    writeProbe(dir, path, CONTENT_A);
    String base;
    try (URLClassLoader loader = loaderOver(dir)) {
      base = versionOf(sources, loader);
    }

    writeProbe(dir, path, CONTENT_A + "# only a comment\n"); // overwrite the SAME path
    String comment;
    try (URLClassLoader loader = loaderOver(dir)) {
      comment = versionOf(sources, loader);
    }

    writeProbe(dir, path, CONTENT_A + "\n\n   \n"); // overwrite the SAME path again
    String whitespace;
    try (URLClassLoader loader = loaderOver(dir)) {
      whitespace = versionOf(sources, loader);
    }

    assertThat(comment).isNotEqualTo(base);
    assertThat(whitespace).isNotEqualTo(base);
    assertThat(whitespace).isNotEqualTo(comment);

    // Content-addressed, not path-addressed: restoring the original bytes at the SAME path
    // restores the original version exactly.
    writeProbe(dir, path, CONTENT_A);
    try (URLClassLoader loader = loaderOver(dir)) {
      assertThat(versionOf(sources, loader)).isEqualTo(base);
    }
  }

  @Test
  void aMissingCrossDomainExtractFailsWithTheSameExceptionAsTheLabelLoading() throws Exception {
    // ADR 0054, decision 1: a missing extract fails the boot, like a missing example query file.
    // The snapshot fails with the identical exception the label loading throws — and it reads ONLY
    // the cross-domain component, so a missing vocabulary extract still fails exactly where it
    // always failed (the label loading), not in the version snapshot.
    try (URLClassLoader loader = loaderOver(dir)) {
      assertThatThrownBy(
              () ->
                  CrossDomainExtractSnapshot.of(
                      new TenantConfiguration.LabelSources(List.of(), List.of(MISSING)), loader))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Vocabulary extract not found on the classpath: " + MISSING);

      // Control: the label loading fails the same way for a missing cross-domain extract.
      assertThatThrownBy(
              () ->
                  VocabularyLabels.load(
                      new TenantConfiguration.LabelSources(List.of(), List.of(MISSING))))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Vocabulary extract not found on the classpath: " + MISSING);

      // Control: a missing VOCABULARY extract does not move the version snapshot at all…
      CrossDomainExtractSnapshot vocabularyOnly =
          CrossDomainExtractSnapshot.of(
              new TenantConfiguration.LabelSources(List.of(MISSING), List.of()), loader);
      assertThat(vocabularyOnly.isEmpty()).isTrue();
      // …and still fails the boot exactly where it always did, in the label loading.
      assertThatThrownBy(
              () -> VocabularyLabels.load(new TenantConfiguration.LabelSources(List.of(MISSING))))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Vocabulary extract not found on the classpath: " + MISSING);
    }
  }

  @Test
  void theVersionAndTheTagAreDeterministicForAnUnchangedConfiguration() throws Exception {
    // Control: no timestamps, no absolute paths — the same configuration and the same bytes always
    // yield the same snapshot material, version and tag, across constructions.
    writeProbe(dir, "cross-domain/a.ttl", CONTENT_A);
    try (URLClassLoader loader = loaderOver(dir)) {
      TenantConfiguration.LabelSources sources =
          new TenantConfiguration.LabelSources(List.of(VOCABULARY), List.of("cross-domain/a.ttl"));

      assertThat(CrossDomainExtractSnapshot.of(sources, loader).material())
          .isEqualTo(CrossDomainExtractSnapshot.of(sources, loader).material());
      assertThat(versionOf(sources, loader)).isEqualTo(versionOf(sources, loader));
      assertThat(tagOf(sources, loader)).isEqualTo(tagOf(sources, loader));
    }
  }
}
