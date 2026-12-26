package be.vlaanderen.omgeving.spiegel.adapter.in.rest.endpoint;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.configuration.TenantConfiguration;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * One immutable snapshot of a tenant's cross-domain label extracts, computed <strong>once per
 * tenant per application start</strong> and shared by the document, collection and dataset
 * description (VOID) handlers of that tenant (spec 094, AC-2.5; ADR 0122, decision 9, as amended by
 * the product owner: a refresh lands at a NEW application start, not as a same-JVM live reload).
 *
 * <p>Only the EXPLICIT cross-domain component of the label sources ({@link
 * TenantConfiguration.LabelSources#crossDomainFiles()}) is fingerprinted — never the vocabulary
 * extracts and never a path convention — so a tenant without cross-domain extracts keeps its exact
 * legacy configuration version, entity tags and pages (AC-3.1). Each file enters in configured
 * order (the order decides label priority, ADR 0122, decision 1) with its classpath path and the
 * SHA-256 of its raw bytes: a refresh rewrites the extract at the same path, so only the content
 * hash moves then, and even a comment-only or whitespace-only byte change moves it (raw-byte
 * hashing, pinned by test).
 *
 * <p>The snapshot holds no cache of its own and never reloads within a boot: it is a plain
 * immutable value created by the bootstrap's route registrar once per tenant and passed to the
 * handlers by construction. A refresh is delivered as a new configuration artefact with a new
 * application start (ADR 0013); same-JVM mutation of the classpath and shared or live-reloading
 * caches are explicitly out of scope and would need a product decision of their own. The bytes are
 * hashed, never logged.
 */
public final class CrossDomainExtractSnapshot {

  /** One fingerprinted cross-domain extract: its classpath path and the SHA-256 of its bytes. */
  public record Entry(String path, String sha256) {}

  private static final CrossDomainExtractSnapshot NONE = new CrossDomainExtractSnapshot(List.of());

  private final List<Entry> entries;

  private CrossDomainExtractSnapshot(List<Entry> entries) {
    this.entries = entries;
  }

  /** The snapshot of the tenant's cross-domain extracts, read from the runtime classpath. */
  public static CrossDomainExtractSnapshot of(TenantConfiguration.LabelSources sources) {
    return of(sources, CrossDomainExtractSnapshot.class.getClassLoader());
  }

  /**
   * The snapshot of the tenant's cross-domain extracts, read through the given class loader (a
   * fresh loader over an isolated artefact directory in tests, so probe paths never collide between
   * parallel runners).
   */
  static CrossDomainExtractSnapshot of(
      TenantConfiguration.LabelSources sources, ClassLoader loader) {
    List<String> files = sources == null ? List.of() : sources.crossDomainFiles();
    if (files.isEmpty()) {
      return NONE;
    }
    List<Entry> entries = new ArrayList<>(files.size());
    for (String file : files) {
      entries.add(new Entry(file, contentHashOf(file, loader)));
    }
    return new CrossDomainExtractSnapshot(List.copyOf(entries));
  }

  /** The empty snapshot of a tenant without cross-domain extracts. */
  public static CrossDomainExtractSnapshot none() {
    return NONE;
  }

  /** Whether the tenant configures no cross-domain extracts. */
  public boolean isEmpty() {
    return entries.isEmpty();
  }

  /** The fingerprinted extracts, in configured order. */
  List<Entry> entries() {
    return entries;
  }

  /**
   * The canonical version material of the cross-domain component: one {@code
   * cross-domain-extract:<path>=<sha256>} segment per file, in configured order, joined by {@code
   * |}; the empty string when the tenant configures none, so consumers can append it only when
   * present and keep their exact legacy digest otherwise.
   */
  public String material() {
    StringBuilder material = new StringBuilder();
    for (Entry entry : entries) {
      if (material.length() > 0) {
        material.append('|');
      }
      material
          .append("cross-domain-extract:")
          .append(entry.path())
          .append('=')
          .append(entry.sha256());
    }
    return material.toString();
  }

  /**
   * The SHA-256 of one extract's raw bytes, as lowercase hex. A missing extract fails the boot with
   * the same exception {@link VocabularyLabels#load} throws (ADR 0054, decision 1: a missing file
   * fails the boot, like a missing example query file).
   */
  private static String contentHashOf(String file, ClassLoader loader) {
    byte[] content;
    try (InputStream input = loader.getResourceAsStream(file)) {
      if (input == null) {
        throw new IllegalStateException("Vocabulary extract not found on the classpath: " + file);
      }
      content = input.readAllBytes();
    } catch (IOException exception) {
      throw new UncheckedIOException("Cannot read vocabulary extract " + file, exception);
    }
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is not available", exception);
    }
  }
}
