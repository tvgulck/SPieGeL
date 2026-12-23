# Performance evidence note — what is measurably known for feature 095

- **Status:** Evidence inventory (read-only research)
- **Date:** 2026-12-23
- **Branch:** `research/performance-evidence` (from `001-dereference-resource-as-rdf`, HEAD `a995f7b`)
- **Scope:** feature 095 ([spec 095](../../specs/095-performance-baseline/spec.md), [ADR 0123](../../adr/0123-performance-baseline-plan.md)), [open question 36](../06-open-questions.md#architecture-and-operations), NFR-PERF-04

## Purpose and method

This note inventories the performance evidence that **demonstrably exists** for feature 095, and marks everything else explicitly as `unmeasured`. It is a read-only investigation: no measurements were taken against any system, no code or existing documentation was changed, and no baseline or threshold values were invented.

At the research time recorded above, the read-only search covered:

- the repository working tree at HEAD `a995f7b` (the research worktree and the main checkout **at that time**), including ignored files;
- the full git history (all branches) for ever-committed log or measurement files;
- the five other SPieGeL worktrees known under `/private/tmp` **at that time** (`spiegel-wt-087-implementation`, `spiegel-wt-088-implementation`, `spiegel-wt-097-trino-temporal-casts`, `spiegel-wt-adapter-test-traceability`, `spiegel-wt-editor-library-spike`);
- the top level of `/private/tmp` (564 entries **at that time**).

Not searched: home directories outside these known project/tmp locations, production systems, and external or confidential sources. No credentials were read or reproduced.

## Result of the search: no raw logs or measurement data found

- **No `*.log` files, no `logs/` directories and no access-log-formatted content** (IP address + HTTP request line patterns) anywhere in the repository working tree. `.gitignore` excludes `*.log` and `logs/` as runtime output, and none are present.
- **Git history (all branches):** no log or measurement-data files were ever committed. The only CSV files in the repo are test fixtures for the CSV adapter (`countries.csv`, `broken.csv`), unrelated to performance.
- **`tools/latency/measure_latency.py` exists** (the client-side measurement script), but **no result files** (CSV or otherwise) produced by it exist in any searched location.
- **The other worktrees** contain only the same repository content; no logs or measurements.
- **`/private/tmp` top level:** all SPieGeL-related files are Maven build/test logs of feature work (features 067–097), HTML rendering baselines, and Trino/Ontop/JDBC experiment outputs — verified by sampling file headers; none are predecessor access logs or latency measurements. Files belonging to other projects were not opened. Maven `target/` directories hold surefire unit-test reports; those are SPieGeL test-execution times, not performance evidence, and are excluded.

**Consequence:** the raw data behind every documented figure below is **not available in this environment**. The figures can be cited as documented aggregates, but they cannot be re-derived, re-aggregated or verified here, and the aggregation queries behind them are not recorded in the repository.

## Documented evidence that exists (aggregates; raw data absent)

All figures in this section are quoted from [`performance.md`](performance.md) ("Reference: UniProt on QLever", "The predecessor today", "Targets"). They are **second-hand evidence**: documented aggregates whose raw logs are absent from every searched location.

### 1. Reference measurement on UniProt (QLever) — external public service, client-side

Source: `performance.md` §Reference, added in commit `6faa3bb` (2026-10-07).

- **What:** 5 request types against `https://sparql.uniprot.org/sparql` (244 billion triples, release 2026_03), measured on 7 October 2026 from a workstation in Flanders; 20 runs per request after one warm-up run, each on a new connection; SPARQL queries cache-busted.
- **Dataset size:** 5 request types × 21 runs = 105 measurements.
- **Documented results** (time to first byte median / p95; total median):

| Request | Size | TTFB median | TTFB p95 | Total median |
|---|---|---|---|---|
| Resource description, Turtle (`P05067`) | 870 kB | 191 ms | 197 ms | 525 ms |
| SPARQL `ASK` on one resource | 41 B | 90 ms | 133 ms | 91 ms |
| SPARQL: all properties of one resource (`LIMIT 500`) | 137 kB | 98 ms | 107 ms | 166 ms |
| SPARQL: labels of 50 resources | 12 kB | 262 ms | 467 ms | 276 ms |
| SPARQL: count of reviewed human proteins | 260 B | 90 ms | 113 ms | 90 ms |

- **Aggregation method:** min/median/p95/max per request type, computed by `tools/latency/measure_latency.py` (script in repo; per-run raw output not retained in the repo). Documented network floor ≈ 65 ms (TCP + TLS); without cache busting the label query took 84 ms instead of 262 ms median.
- **Limitations / why not extrapolable:** client-side, including the network; a public external service — not the predecessor and not SPieGeL; it says nothing about the server-side targets of NFR-PERF-01 to 03 and nothing about the department's tenants or load.

### 2. Predecessor `/doc` samples — two short windows, all domains together

Source: `performance.md` §The predecessor today, added in commit `b4e77f5` (2026-10-16).

- **Time windows:** 48 minutes on 7 October 2026 (13:55–14:42 UTC) and 85 minutes on 8 October 2026 (07:31–08:56 UTC).
- **Dataset size:** 3,977 `/doc` requests (7 Oct) and 1,984 `/doc` requests (8 Oct), all domains together. No `/id`, `/sparql` or front-page counts.
- **Documented results** (requests / median / p95 per domain):

| Domain | 7 Oct: requests | median | p95 | 8 Oct: requests | median | p95 |
|---|---|---|---|---|---|---|
| `algemeen` | 1,205 | 4.9 s | 9.4 s | 466 | 4.2 s | 18.3 s |
| `cbb` | 1,090 | 0.6 s | 22.8 s | 803 | 4.8 s | 10.2 s |
| `dba` | 691 | 1.3 s | 28.6 s | 45 | 3.5 s | 8.4 s |
| `imjv` | 530 | 0.9 s | 29.0 s | 9 | 7.6 s | 9.2 s |
| `dsi` | 419 | 16.6 s | 33.1 s | 641 | 4.7 s | 22.4 s |
| All domains | 3,977 | 4.0 s | 27 s | 1,984 | 4.6 s | 17.0 s |

- **Load (documented):** 7 Oct median 62 requests/minute, maximum 214/minute; 8 Oct median 14/minute, burst up to 274/minute in the first five minutes. Bursts come mostly from one domain.
- **Slow requests (documented):** 16 % (7 Oct) and 10 % (8 Oct) took longer than 10 s; the longest took 52 s; in quiet minutes (≤ 20 requests) the median is still 4.9 s; XSLT rendering alone takes a median of 2–4 s; the store of `algemeen` aborted or cancelled 125 queries in two years.
- **Repetition and media mix (documented, 8 Oct sample only):** 22 % of requests repeated a resource (1,531 distinct resources in 1,964 requests); requests spread almost evenly over Turtle, HTML, RDF/XML, plain text, JSON-LD and XML.
- **Aggregation method:** not recorded in the repo (per-domain counts/median/p95 per window; underlying log lines and queries absent). Duration data exists only because the predecessor logs it per request.
- **Limitations / why not extrapolable:** two samples of single afternoons/mornings on two consecutive days; the predecessor's log is **reset on every deployment**; load comes in bursts that differ per day and per domain; no per-media-type counts (only the qualitative "spread almost evenly"); no status-code distribution; no counts for `/id`, `/sparql` or front pages; no multi-week coverage.

### 3. Umbrella-domain reverse-proxy log — two non-consecutive days

Source: `performance.md` §The predecessor today (commit `b4e77f5`).

- **Time windows:** Friday 2 October 2026 and Sunday 4 October 2026, both complete days (the once-per-minute health check shows no missing minutes), for one host name only: `data.omgeving.vlaanderen.be` (domain `algemeen`).
- **Dataset size:** 3,732 requests (2 Oct) and 1,202 requests (4 Oct), excluding health checks; of which `/doc` + `/id`: 1,846 (1,177 distinct resources) and 406.
- **Documented results:**

| | Friday 2 October 2026 | Sunday 4 October 2026 |
|---|---|---|
| Requests, without health checks | 3,732 | 1,202 |
| of which `/doc` and `/id` | 1,846 (1,177 distinct resources) | 406 |
| Busiest minute / busiest hour | 139 / 542 | 101 / 188 |
| Client addresses | 1,071 | 311 |
| Answered `4xx` | 31 % | 49 % |
| Answered `5xx` | 27 | 24 |
| Health checks that failed | 43 of 1,441 (**97.0 %** available) | 35 of 1,440 (**97.6 %** available) |

- **Aggregation method:** not recorded in the repo.
- **Limitations / why not extrapolable:** two days only (a Friday and a Sunday), one host name — no other domains; the proxy log **has no request duration**, so no response times from the outside; the log export stops at 10,000 rows; internal traffic (other domains resolving labels of `algemeen`) is invisible in this log.

### 4. Store availability and loading patterns (from store logs)

Source: `performance.md` §The predecessor today (commit `b4e77f5`).

- **Documented:** `zendantennes` store restarted 65 times in seven years, online again after ≈ 1.5 minutes each, and is loaded incrementally every night at 22:00 (≈ 50 update requests); `algemeen` store restarted 17 times in two years (after ≈ 10 seconds), is mostly static, has one graph cleared every night at 22:00, and was set up again on 14 days since January 2025.
- **Limitations:** store logs only; they do not show outages of the proxy, network or predecessor, so they cannot measure NFR-PERF-05; the underlying logs are absent from every searched location.

### Untraceable derivation flagged

The target table in `performance.md` states that the 48-minute sample "gives at least 8 `/doc` requests per second over all domains". Arithmetic on the documented sample figures gives ≈ 1.4 requests/second on average (3,977 requests in 48 minutes), a median of 62/minute and a maximum of 214/minute (≈ 3.6/s); the 85-minute sample peaks at 274/minute (≈ 4.6/s). **How "at least 8/s" follows from these samples is not recorded anywhere in the repository.** This note does not resolve that discrepancy; it records the derivation as untraceable. Resolving it requires the raw log or the original aggregation, and the peak load per tenant remains `unmeasured` either way.

## Explicit gaps — `unmeasured`

Everything below is **unmeasured**. Per spec 095 (AC-5.1 to 5.3) and ADR 0123 (decision 5), no value may be invented for these fields; targets exist only in NFR-PERF-01 to 05 and are referenced, not copied as results.

**Predecessor baseline (open question 36, phase 1):**

- Request counts per tenant per kind of request (`/doc`, `/id`, `/sparql`, front page) over ≥ 4 consecutive weeks including busy days: `unmeasured` (only two short `/doc` samples and two days for one host name exist)
- Peak requests/second per tenant (busiest minute and busiest hour), with date: `unmeasured`
- Media-type distribution per tenant: `unmeasured` (only a qualitative statement for one 85-minute sample)
- Response-time median/p95 from the proxy (from the outside): `unmeasured` (the proxy log has no duration field; `%D` or equivalent not yet enabled)
- Error rate (share `4xx`/`5xx`) per tenant over weeks: `unmeasured` (only two days for one host name)
- Share of repeated resources over weeks: `unmeasured` (22 % in one 85-minute sample only)
- Share of internal vs external traffic for `algemeen`: `unmeasured` (suspected, not confirmed; the samples come from different days)
- Proxy-level counts for the other domains (spec 095 lists `algemeen`, `cbb`, `dba`, `dsi`, `imjv`, `zendantennes`; further domains exist per `02-current-platform/data-domains.md`): `unmeasured`
- Availability over any month (NFR-PERF-05): `unmeasured` (only two single days at 97.0 % / 97.6 % on one host name, from health checks)

**SPieGeL side (phase 2) — every field `unmeasured`:**

- Response-time median/p95 (cached and uncached), store query p95, sustained throughput, error rate, `429` count, incomplete descriptions, cache-refresh failures, CPU/memory/connection-pool usage, refusal behaviour beyond 2× peak — all `unmeasured`; no representative SPieGeL deployment or dataset exists (the 24-line development fixture is explicitly unfit), and SPieGeL's own Micrometer metrics (`spiegel.requests` and counters) have never been recorded under load.

## Remaining measurement needs (from ADR 0123 and spec 095)

1. **Phase 1 — predecessor baseline:** enable request-duration logging on the reverse proxy (for example Apache's `%D`) with its enable date recorded; run the ≥ 4-week baseline aggregated **in the central logging** (the raw export stops at 10,000 rows), per tenant, per kind of request, per media type, per window, with median/p95 once duration data exists.
2. **Reproducibility:** record the aggregation queries and time windows with every figure (AC-1.5) — today no aggregation query is recorded in the repository, which is why the documented aggregates cannot be verified or re-derived.
3. **Phase 2 — SPieGeL load test:** build a load-test environment with a representative dataset (product choice, Open Choices 2); replay the measured request mix at rising concurrency levels; read the server-side targets from Micrometer via `/admin/metrics`; measure both cache states and every access level; record the full context per run (AC-4.1).
4. **Open Choices:** settle the peak-load definition, dataset size/source, hold durations, error-rate and resource-utilisation ceilings, and the concurrency ladder with the product owner **before** the first SPieGeL-side run (spec 095, Open Choices 1–6).

## Source files

- `docs/analysis/03-requirements/performance.md` — all documented aggregates quoted above
- `docs/analysis/03-requirements/non-functional.md` — NFR-PERF-01 to 05 (targets, referenced only)
- `docs/analysis/06-open-questions.md` — question 36 (and question 42)
- `docs/adr/0123-performance-baseline-plan.md` — the measurement plan (decisions 1–7)
- `docs/specs/095-performance-baseline/spec.md` — result template (all fields `unmeasured`) and Open Choices
- `tools/latency/measure_latency.py` — client-side measurement script (no result files exist)
- Git history: commit `6faa3bb` (2026-10-07, UniProt reference + script), commit `b4e77f5` (2026-10-16, predecessor baseline aggregates), commit `fe01e12` (ADR 0123 + spec 095)

## Statements

- No measurements were taken against production or any other system for this note; it is a read-only inventory of existing evidence.
- No baseline, threshold or target value is invented here; targets are referenced only from NFR-PERF-01 to 05.
- No credentials, IP addresses or confidential data are reproduced; the searched locations contained none relevant to this note.
- This note adds one new file and changes no existing file; `mkdocs.yml` navigation is deliberately not updated (repository convention: navigation updates land as their own docs commit).
