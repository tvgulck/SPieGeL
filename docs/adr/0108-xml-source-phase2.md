# 0108. IRI-valued XPath mappings, the document's xml:lang, and a streaming reader for large XML files

- **Status:** Accepted (implemented in feature 080, branch `feature/080-xml-source-phase2`)
- **Date:** 2026-12-23

## Context

FR-DS-02 phase 2 for the XML source. ADR 0085 made the XML source (feature 057) deliberately
literal-only and read the **whole file into memory once, at boot**, and named as explicit later
phases: IRI-valued XPath mappings, `xml:lang` from the document, namespace-aware mappings, XSD
validation and streaming reads. Two of those later phases are now due, mirroring what the sibling
file sources already received: feature 050 (ADR 0077) added the `iri` option to the csv/json
mappings, and features 065/066 (ADR 0093, ADR 0094) gave the CSV and JSON sources threshold-based
streaming readers so large dumps no longer have to fit in memory. A domain that keeps a large XML
dump currently cannot publish it at all without holding the whole document — and the subject index
built over it — in memory. The forces at play: the hexagonal rule that outbound adapters implement
the application's ports and define their own configuration types (ADR 0028, decision 4); the
insertion-position rule that new configuration components are appended at the END of the records,
with a keeping overload so existing call sites compile unchanged; the shared-file discipline that
freezes every bootstrap record except the XML mapping; the fail-fast-at-boot philosophy of the file
sources; the security requirement that no parser ever resolves DTDs or external entities (XXE); and
the wish that every existing configuration behaves byte-for-byte identical.

## Decision

- **IRI-valued XPath mappings.** An optional **`iri` flag** (boolean, default `false`) is appended
  at the END of the adapter's **`XmlXPathMapping`** record and of the bootstrap's nested
  **`DataSourceProperties.XPathMapping`** record, each with a **keeping overload** of the previous
  arity so every existing call site compiles unchanged; `ApplicationConfig` maps it through (ADR
  0028, decision 4). When `true`, a **non-blank** value becomes a triple whose **object is an IRI
  resource** — the value treated as an **absolute IRI as-is**, no resolution, no data-value
  validation beyond blank-skipping; a blank value yields no triple. `datatype` and `language` are
  ignored on an `iri` mapping (an IRI object has neither), exactly as ADR 0077 decided for the
  csv/json mappings. When absent or `false`, the phase-1 literal behaviour is unchanged.
- **The document's `xml:lang` as the language fallback.** When a mapping declares **no language**,
  the literal takes the language tag of the **nearest `xml:lang`** of the value node or its
  ancestors, walking up from the first node the mapping XPath matches — for an attribute value,
  from the element that carries the attribute. The precedence is deliberate: the mapping's
  `language` option wins over the document; a mapping `datatype` also wins over the document's
  `xml:lang`, because a typed literal cannot carry a language tag; an explicitly empty
  `xml:lang=""` **undeclares** the language and stops the walk; with no `xml:lang` anywhere the
  literal stays plain, byte-for-byte the phase-1 behaviour. The value itself keeps coming from the
  same XPath string-value evaluation as phase 1; the node is read additionally, only for the
  language.
- **Threshold-based hybrid reading, module-local, mirroring the CSV source (ADR 0093).** A new
  constant **`XmlTable.DEFAULT_MAX_IN_MEMORY_ROWS` = 50_000** record elements is the documented
  default. The threshold counts **record elements** — the direct measure of what the index retains
  — and works uniformly for `classpath:` and file locations, which a byte-size check cannot do for
  classpath resources. When the rows XPath is a **simple absolute path** of element names (e.g.
  `/countries/country`, the documented form), a **streaming (StAX) pass** at boot counts the records
  and validates the whole file, retaining nothing: a file with **more** records than the threshold
  is never retained — the table reports **`materialised() == false`**, `rows()` refuses with
  `IllegalStateException` (the converged contract of ADR 0103) — and the repository answers each
  query by **streaming** the file through **`XmlTable.streamRows`**, converting only the records
  that render the requested subject IRI through the **same triple conversion** as the indexed path.
  A file **at or below** the threshold is then parsed into memory exactly as phase 1 did, so small
  files keep byte-for-byte identical behaviour (the boot parses them twice: once streaming to
  count, once into memory — boot I/O, not behaviour, changes). A rows XPath that is **not** a
  simple absolute path keeps the phase-1 in-memory read at any size; extending the streamable
  subset is a named later phase, not a silent gap.
- **Streamed records are small in-memory elements of their own.** `XmlTable.streamRows` matches
  record elements by their element names as written — mirroring the non-namespace-aware phase-1
  parser — and hands each record to the caller as a small element built from the streaming events,
  so the mapping XPaths, the subject-template placeholders and the `xml:lang` walk evaluate exactly
  as on the in-memory rows. An **`xml:lang` in scope on an ancestor** of the record is carried onto
  the record element (a record's own `xml:lang` wins), so a streamed source tags its literals
  exactly like the in-memory read. Both parsers stay hardened: the streaming reader refuses a
  `DOCTYPE` outright and never resolves external entities (no XXE), like the DOM parser.
- **Streaming fails fast instead of answering silently differently.** A streamed record is read
  alone, so a mapping XPath or subject-template placeholder that can **reach outside the record
  element** — an absolute XPath, a parent step, an axis such as `ancestor::` or `following::` —
  would silently match nothing where the in-memory read could match. Streaming mode therefore
  **refuses them at boot** (a conservative syntactic check), and applies the check only in
  streaming mode, so every existing in-memory configuration keeps working unchanged. The subject
  template is validated in **both** read modes, so a typo stops the boot even when the file is
  streamed.
- **The repository keeps every wiring signature.** The existing constructors delegate to a new
  overload `(URI, String, String, List<XmlXPathMapping>, Integer reloadSeconds, int
  maxInMemoryRows)`; a **`null` index marks streaming mode**, and a public **`isStreaming()`**
  exposes the mode, mirroring `CsvResourceRepository`. **Reload keeps its meaning, scoped to the
  index** (ADR 0077): the stat-throttle-re-index machinery serves the in-memory index only; a
  streamed source re-reads the file on every query anyway, so its content is always current and
  `reloadSeconds` does not throttle it. A reload **re-evaluates the threshold**: a file that grows
  past it flips the source from indexed to streaming.
- **Wiring, append-only.** The bootstrap's **`XmlMapping`** gains **`maxInMemoryRows`**
  (`Integer`, `null` = the documented default) appended at the END, with a keeping overload — YAML
  key `xml-mapping.max-in-memory-rows`; `ApplicationConfig` passes it to the new constructor
  overload, and a negative value fails the boot at the mapping, like the csv threshold of feature
  071. The **`ConfigurationValidator`** refuses a negative `max-in-memory-rows`; the `iri` flag
  needs no rule (`datatype`/`language` are ignored on it, and the existing both-datatype-and-language
  rule still applies). `application.yml` carries a commented example of both new options. The
  health probe needs no change: `XmlTable.load` is itself threshold-aware, so it parses a large
  file without retaining it. **No new dependencies**: the streaming reader uses only the
  JDK-builtin StAX API (`javax.xml.stream`), so the enforcer's dependency-convergence rule is
  untouched.

## Consequences

- A domain publishes **real links** from its XML extract by configuration alone (`iri: true` on a
  mapping), and the document's own **`xml:lang` tags its literals** when the mapping declares no
  language — with the mapping's explicit options always winning.
- **Large XML dumps no longer have to fit in memory**, at boot or per query; small files keep the
  fast in-memory index and byte-for-byte identical behaviour, and the whole pre-existing suite
  stays green unchanged.
- **Boot still parses the whole file once** for a streamed source — the fail-fast guarantee is
  preserved; what becomes bounded is memory, not boot I/O. Each streamed query re-parses the whole
  file: O(file size) per query is the accepted trade-off, exactly as ADR 0093 accepted it for CSV.
  An on-disk subject index (byte offsets per rendered subject, as ADR 0094 built for JSON) is a
  later phase, not a silent gap.
- **Streaming is deliberately narrower than the in-memory read**: it requires a simple absolute
  rows XPath and record-relative mapping XPaths, and refuses the rest at boot rather than answering
  silently differently. A large file with a complex rows XPath keeps the phase-1 in-memory read.
  Namespace-aware mappings and XSD validation remain explicit later phases, as ADR 0085 named them.
- **Every existing configuration behaves exactly as before**: the defaults (`iri` absent,
  `max-in-memory-rows` absent) reproduce phase 1 for every file at or below 50_000 records, the
  keeping overloads leave every call site compiling unchanged, and no shared record other than the
  XML mapping was touched.
- Central integration still adds the navigation entries (ADR index, mkdocs nav) — both outside
  this feature's shared-file discipline.
