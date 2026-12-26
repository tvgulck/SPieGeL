package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AC-2.5 two-process restart evidence (spec 094, ADR 0122 decision 9, as amended by the product
 * owner: a refresh lands at a NEW application start). This test launches {@link
 * CrossDomainRestartProbe} in <strong>separate process JVMs</strong> — the only honest way to show
 * a refreshed extract, because {@code VocabularyLabels} keeps a static label cache and the approved
 * contract is a process-JVM restart, not a same-JVM live reload (which remains unapproved and out
 * of scope).
 *
 * <p>Every start wires the tenant through the <strong>real Spring Binder → {@link
 * ApplicationConfig}</strong> mapping, builds ONE shared {@code CrossDomainExtractSnapshot} per
 * tenant, a real {@code InMemoryDescriptionCache} bound to the boot id, and real {@code
 * DocumentEndpointHandler} / {@code DatasetDescriptionHandler} requests. The extract is read from
 * an isolated per-test directory on the subprocess classpath, which this test rewrites (atomically)
 * between starts.
 *
 * <p><strong>The bootId nuance (review turn 2), made precise.</strong> Production {@code
 * DeploymentInfo} is a random UUID per process boot. {@code EntityTags.weakTag}
 * (document/collection) already includes that bootId, so document tags of an UNCHANGED legacy
 * configuration differ across two real restarts — old-tag=200 across distinct bootIds therefore
 * does NOT isolate extract invalidation. {@code DatasetDescriptionHandler.weakTag} (VOID) does NOT
 * include the bootId, so VOID tags of an unchanged configuration are stable across restarts. The
 * evidence below therefore uses two complementary layers:
 *
 * <ul>
 *   <li><strong>Layer 1 — fixed bootId (synthetic control).</strong> The bootId is held constant
 *       across two starts so that ONLY the extract bytes move; the document- and VOID-tag changes
 *       are then attributable to the extract content alone.
 *   <li><strong>Layer 2 — random bootIds (real restart).</strong> Distinct production-like UUIDs
 *       model a real process restart: fresh cache, refreshed visible label, own-tag revalidation.
 *       Because distinct bootIds themselves move document tags, this layer claims the restart
 *       behaviour, not extract-hash isolation (layer 1 provides that); the bootId-independent VOID
 *       tag is called out separately.
 *   <li><strong>Legacy control.</strong> A no-cross-domain configuration across two random bootIds
 *       shows the bootId effect directly: document tags move, VOID tags do not.
 * </ul>
 */
class CrossDomainRestartTest {

  private static final String EXTRACT_REL = "cross-domain/refresh-extract.ttl";
  private static final String PUBLISHER = "https://data.algemeen.example.org/id/concept/9001";
  private static final String LABEL = "http://www.w3.org/2000/01/rdf-schema#label";
  private static final String FIXED_BOOT = "ac25-fixed-boot";
  private static final long TIMEOUT_SECONDS = 90;

  /** Isolated extract directory per test, so parallel runners never share probe paths. */
  @TempDir Path extractDir;

  /** Layer 1: at a FIXED boot id, only the extract bytes move between two starts. */
  @Test
  void fixedBootIsolatesTheExtractBytesFromTheBootId() throws Exception {
    writeExtract("Een");
    Map<String, String> start1 = start(FIXED_BOOT, "cross", null, null);
    writeExtract("Twee");
    // start2 revalidates with start1's tags (passed as the optional old-tag arguments).
    Map<String, String> start2 =
        start(FIXED_BOOT, "cross", start1.get("docTag"), start1.get("voidTag"));

    // Same boot id on both starts: the bootId is held constant, so only the extract bytes differ.
    assertThat(start1.get("bootId")).isEqualTo(FIXED_BOOT);
    assertThat(start2.get("bootId")).isEqualTo(FIXED_BOOT);
    assertThat(start1.get("snapshotMaterial")).isNotEqualTo(start2.get("snapshotMaterial"));

    // The extract content moves BOTH tags at the same boot id.
    assertThat(start1.get("docTag")).isNotEqualTo(start2.get("docTag"));
    assertThat(start1.get("voidTag")).isNotEqualTo(start2.get("voidTag"));

    // …while the RDF payloads stay byte-identical (AC-1.4: cross-domain labels are presentation
    // only, never RDF enrichment) — only the tag and the HTML label move.
    assertThat(start1.get("docRdfSha256")).isEqualTo(start2.get("docRdfSha256"));
    assertThat(start1.get("voidRdfSha256")).isEqualTo(start2.get("voidRdfSha256"));

    // The refreshed label is visible in the actual VOID HTML body: Een before, Twee after.
    assertThat(start1.get("voidHtmlHasEen")).isEqualTo("true");
    assertThat(start1.get("voidHtmlHasTwee")).isEqualTo("false");
    assertThat(start2.get("voidHtmlHasEen")).isEqualTo("false");
    assertThat(start2.get("voidHtmlHasTwee")).isEqualTo("true");
    assertThat(start1.get("voidHtmlSha256")).isNotEqualTo(start2.get("voidHtmlSha256"));

    // Each process start begins with a fresh cache (bound to the boot id), then fills it.
    assertThat(start1.get("cacheSizeAtBoot")).isEqualTo("0");
    assertThat(start2.get("cacheSizeAtBoot")).isEqualTo("0");
    assertThat(start1.get("cacheSizeAfterDoc")).isEqualTo("1");

    // Revalidation on start2 with start1's STALE tags: answered 200 with the full current body and
    // the NEW tag — not a wrong 304. With start2's OWN tags: 304.
    assertThat(start2.get("docRevalOldTagStatus")).isEqualTo("200");
    assertThat(start2.get("docRevalOldTagETag")).isEqualTo(start2.get("docTag"));
    assertThat(start2.get("voidRevalOldTagStatus")).isEqualTo("200");
    assertThat(start2.get("voidRevalOldTagETag")).isEqualTo(start2.get("voidTag"));
    assertThat(start2.get("docRevalOwnTagStatus")).isEqualTo("304");
    assertThat(start2.get("voidRevalOwnTagStatus")).isEqualTo("304");
  }

  /** Layer 2: distinct random boot ids model a real process-JVM restart. */
  @Test
  void randomBootModelsARealProcessRestart() throws Exception {
    writeExtract("Een");
    Map<String, String> start1 = start("RANDOM", "cross", null, null);
    writeExtract("Twee");
    Map<String, String> start2 = start("RANDOM", "cross", null, null);

    // Distinct production-like random boot ids: a real restart, not a fixed-boot control.
    assertThat(start1.get("bootId")).isNotEqualTo(start2.get("bootId"));
    // Each start's real cache is bound to its OWN boot id and begins empty (fresh cache).
    assertThat(start1.get("cacheBootId")).isEqualTo(start1.get("bootId"));
    assertThat(start2.get("cacheBootId")).isEqualTo(start2.get("bootId"));
    assertThat(start1.get("cacheSizeAtBoot")).isEqualTo("0");
    assertThat(start2.get("cacheSizeAtBoot")).isEqualTo("0");

    // The refreshed cross-domain label is visible in the actual VOID HTML body after the restart.
    assertThat(start1.get("voidHtmlHasEen")).isEqualTo("true");
    assertThat(start2.get("voidHtmlHasTwee")).isEqualTo("true");
    assertThat(start2.get("voidHtmlHasEen")).isEqualTo("false");

    // The RDF payload is unchanged across the restart (no extract enrichment).
    assertThat(start1.get("voidRdfSha256")).isEqualTo(start2.get("voidRdfSha256"));

    // The bootId-independent VOID tag moves with the extract content even across random bootIds.
    assertThat(start1.get("voidTag")).isNotEqualTo(start2.get("voidTag"));
    // The document tag also moves — but distinct bootIds alone move it too (see the legacy
    // control),
    // so this layer does not by itself isolate the extract effect on the document tag; layer 1
    // does.
    assertThat(start1.get("docTag")).isNotEqualTo(start2.get("docTag"));

    // Each start revalidates its OWN current tag with 304.
    assertThat(start1.get("docRevalOwnTagStatus")).isEqualTo("304");
    assertThat(start2.get("docRevalOwnTagStatus")).isEqualTo("304");
    assertThat(start2.get("voidRevalOwnTagStatus")).isEqualTo("304");
  }

  /**
   * Legacy control: an UNCHANGED no-cross-domain configuration across two random bootIds. This
   * shows the bootId effect directly and precisely: the document tag (which includes the bootId)
   * moves, while the VOID tag (which does not) is stable — so "tags differ across two real
   * restarts" is true of document tags but not of VOID tags, and only layer 1 isolates the extract
   * effect on the document tag.
   */
  @Test
  void legacyControlShowsTheBootIdEffectOnDocumentTagsButNotVoidTags() throws Exception {
    Map<String, String> startA = start("RANDOM", "legacy", null, null);
    Map<String, String> startB = start("RANDOM", "legacy", null, null);

    assertThat(startA.get("bootId")).isNotEqualTo(startB.get("bootId"));
    // No cross-domain component: empty snapshot, no label rendered.
    assertThat(startA.get("snapshotEmpty")).isEqualTo("true");
    assertThat(startB.get("snapshotEmpty")).isEqualTo("true");
    assertThat(startA.get("voidHtmlHasEen")).isEqualTo("false");
    assertThat(startA.get("voidHtmlHasTwee")).isEqualTo("false");

    // Document tag includes the bootId: it moves across two real restarts of an UNCHANGED config.
    assertThat(startA.get("docTag")).isNotEqualTo(startB.get("docTag"));
    // VOID tag does not include the bootId: it is stable across restarts of an unchanged config.
    assertThat(startA.get("voidTag")).isEqualTo(startB.get("voidTag"));
    // And the RDF payloads are identical (same unchanged configuration).
    assertThat(startA.get("voidRdfSha256")).isEqualTo(startB.get("voidRdfSha256"));
  }

  /**
   * Writes the extract with the given single nl label, atomically replacing any previous version.
   */
  private void writeExtract(String label) throws IOException {
    Path file = extractDir.resolve(EXTRACT_REL);
    Files.createDirectories(file.getParent());
    Path temp = file.resolveSibling(file.getFileName() + ".new");
    Files.writeString(
        temp,
        "<" + PUBLISHER + "> <" + LABEL + "> \"" + label + "\"@nl .\n",
        StandardCharsets.UTF_8);
    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }

  /**
   * Launches one probe start in its own JVM and returns its {@code KEY=value} output. The isolated
   * extract directory is placed FIRST on the subprocess classpath so the probe reads this test's
   * extract. Output is redirected to a file (no pipe-buffer deadlock) and the wait is bounded.
   */
  private Map<String, String> start(
      String bootId, String scenario, String oldDocTag, String oldVoidTag) throws Exception {
    String javaBin =
        System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
    String classpath = extractDir + File.pathSeparator + System.getProperty("java.class.path");
    java.util.List<String> command =
        new java.util.ArrayList<>(
            java.util.List.of(
                javaBin,
                "-cp",
                classpath,
                "be.vlaanderen.omgeving.spiegel.CrossDomainRestartProbe",
                bootId,
                scenario));
    if (oldDocTag != null) {
      command.add(oldDocTag);
      command.add(oldVoidTag);
    }
    Path output = Files.createTempFile("ac25-probe", ".log");
    Process process = null;
    try {
      ProcessBuilder builder = new ProcessBuilder(command);
      builder.redirectErrorStream(true);
      builder.redirectOutput(output.toFile());
      process = builder.start();
      boolean finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
      String text = Files.readString(output, StandardCharsets.UTF_8);
      assertThat(finished)
          .as("probe start did not finish within %ss:\n%s", TIMEOUT_SECONDS, text)
          .isTrue();
      assertThat(process.exitValue()).as("probe start failed:\n%s", text).isEqualTo(0);
      return parse(text);
    } finally {
      // Review turn 3 (LOW): never leak a child JVM or the evidence file. Destroy the probe JVM if
      // it is still alive after a timeout or a failed assertion, and delete the output file only
      // here in finally — after the assertions have read it — so the evidence survives a failure
      // for diagnosis instead of being removed before the assertion runs.
      if (process != null && process.isAlive()) {
        process.destroyForcibly();
      }
      Files.deleteIfExists(output);
    }
  }

  private static Map<String, String> parse(String output) {
    Map<String, String> values = new HashMap<>();
    for (String line : output.split("\\R")) {
      int equals = line.indexOf('=');
      if (equals > 0) {
        values.put(line.substring(0, equals), line.substring(equals + 1));
      }
    }
    return values;
  }
}
