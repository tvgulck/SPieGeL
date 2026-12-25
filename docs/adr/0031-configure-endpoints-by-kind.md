# 0031. Configure endpoints by kind, and register them as Spring MVC routes

- **Status:** Accepted
- **Date:** 2026-12-17

## Context

The [core specification](../spiegel-core.md) (in Dutch) describes SPieGeL as an application that is deployed in different contexts through configuration only. The mechanism of [Cool URIs](https://www.w3.org/TR/cooluris/) is fixed: hash URIs (§4.1) and `303` URIs forwarding to one generic document (§4.2), but not `303` URIs forwarding to different documents (§4.3). The URLs are not:

- datasets identify their resources with URIs of any shape, and one dataset may use several shapes;
- how a resource's URI leads to the URL of its document differs per deployment;
- redirects may be answered by a reverse proxy instead of SPieGeL;
- besides documents and redirects, a deployment may need SPARQL endpoints, home pages, static files, lists and others, each optional, and several of a kind.

The decisions so far start from something narrower. [ADR 0028](0028-tenant-configuration-in-yaml.md) configures *resource types*, each with a pair of templates, `/id/…` and `/doc/…`, from which the resource's URI follows. Other paths, such as `/sparql`, are fixed. [ADR 0022](0022-edge-concerns.md) has SPieGeL answer every `303`. A tenant is matched per URI template, by host name or by a path variable, so the templates change with the infrastructure in front of SPieGeL.

[ADR 0030](0030-coding-conventions.md) asks for Spring's own features where they fit. Routes that come from configuration cannot be annotations on a controller. Spring MVC offers three ways:

| | A. Register routes at start-up | B. Functional routes | C. A router of our own |
|---|---|---|---|
| How | `RequestMappingHandlerMapping.registerMapping`, once per endpoint | a `RouterFunction` built from the configuration | one controller for every path, which finds the endpoint itself |
| For | content negotiation with `produces`, message converters and exception handlers work as for `@GetMapping` | compact and explicit | full control over precedence |
| Against | Spring decides which template is the most specific | no `produces`: we would write content negotiation ourselves | rebuilds what Spring does, against ADR 0030 |

### What was tested

A throwaway application on Spring Boot 4.1.3 (Spring Framework 7.0.11) registered nine endpoints for each of two tenants with approach A, one tenant matched by host name and one by a path prefix. It confirmed that:

- an endpoint works as one handler object that holds its own configuration, with the template's variables as a `Map`;
- a custom `RequestCondition` that first finds the tenant, by path prefix and then by host name, keeps tenants with the same templates apart, also behind a proxy that sends `X-Forwarded-Host`;
- patterns in variables (`{id:[0-9]+}`) and multi-segment variables (`{*path}`) work. A value that does not match its pattern is offered to the next template that matches;
- `/doc/emissie/{id}` wins from `/doc/{concept}/{id}`;
- `produces`, `406`, `405` and `@RestControllerAdvice` behave as for annotated controllers;
- Actuator's paths win from a tenant's template that also matches them.

It also showed what SPieGeL has to add:

- **Overlapping templates are not found at start-up.** `/x/{a}/c` and `/x/b/{z}` were both accepted, and `/x/b/c` then gave `500`. Spring refuses only two identical templates, not `/doc/{a}/{b}` next to `/doc/{c}/{d}`.
- **Variables are percent-decoded.** `/doc/organisatie/a%20b` gave the variable `a b`, which is not valid in an IRI.
- **A multi-segment variable always comes last.** For `/eli/x`, the template `/{one}/{two}` won from `/eli/{*path}`.
- **A path prefix is matched on any host,** including the host of a tenant that is matched by host name. Setting both in `match` prevents that.

## Decision

1. **The endpoint is the unit of configuration.** Every request is mapped to exactly one configured endpoint of one tenant, and that endpoint's configuration holds all that is needed to handle it. Endpoints replace the resource types of ADR 0028.

2. **An endpoint has a kind.** Every kind is optional, and a tenant can have several endpoints of one kind:

    | Kind | What it does | Own configuration |
    |---|---|---|
    | `document` | describes a resource, with content negotiation; the core of SPieGeL | resource URI template, data source, profiles (each with its queries, HTML view and JSON-LD context). The queries define what the description holds ([ADR 0032](0032-configured-queries-define-a-description.md)). An endpoint without profiles uses the profile `default`, with SPieGeL's default queries; one with several names its default with `default-profile`. A default per media type is settled when profiles are negotiated (FR-CN-03, phase 2) |
    | `redirect` | redirects to another URL | location template, status |
    | `sparql` | a SPARQL 1.1 Protocol endpoint | data source |
    | `page` | a home or portal page in HTML | view, queries of its blocks |
    | `static` | static files, such as JSON-LD contexts | location of the files |
    | `collection` | a list of resources; the name is reserved, its behaviour is [open question 45](../analysis/06-open-questions.md#architecture-and-operations) | — |

    A vocabulary, an ELI path or a Skolem IRI needs no kind of its own: it is a `document` endpoint. A further kind is a new controller with its configuration type. Actuator's endpoints are Spring Boot's own and not part of a tenant. Paths that a standard fixes, such as `/robots.txt`, `/sitemap.xml` and `/.well-known/void`, are registered by SPieGeL for every tenant.

3. **A document endpoint says which resource it describes with a template for the resource's URI,** filled in with the variables of its path. The template is independent of the endpoint's URL: it may have any shape and any host, and may end in a fixed fragment, such as `https://data.example.org/emissie/{id}#id`. The URI is built from the path as sent, still percent-encoded; patterns are matched against the decoded value. This is the first *resource URI resolver*. Others, such as a `?uri=` parameter or a lookup in the data, may follow ([open question 46](../analysis/06-open-questions.md#uri-policy)).

4. **A document endpoint can describe a document together with its hash URIs.** A client never sends the fragment to the server, so a request for `/ns/cbb#Exploitatie` arrives as `/ns/cbb`. With `describes: document-and-fragments`, the default queries fetch the triples about:
    - the resource of the resource URI template, as for any document endpoint;
    - the document's own public URL, without a format suffix;
    - every resource whose URI is that URL followed by `#` and a fragment.

    The first two may be the same. They differ when a vocabulary has a URI of its own: `/ns/cbb` then describes the ontology `/id/ontology/cbb`, with its title and version, and the terms under `/ns/cbb#`. How the queries find the fragments is [open question 47](../analysis/06-open-questions.md#architecture-and-operations).

    An endpoint's own queries decide for themselves, as for any description ([ADR 0032](0032-configured-queries-define-a-description.md)). The ceiling on the size of a description (NFR-OPS-09) still applies. The default is `describes: resource`.

5. **Redirects are optional.** A redirect endpoint's location is a template with the same variables as its path. Its status is `303` by default; `301` serves a whole URI pattern that has moved (FR-URI-11). A deployment whose proxy answers the `303` leaves the endpoint out. Nothing then answers `/id/…` in SPieGeL, so a request that still arrives gets `404`.

6. **The tenant is found first, then the endpoint.** A tenant has one rule, `match`: a host name, a path prefix, or both, in which case both must hold. A path prefix is an internal path to which the proxy forwards, such as `/imjv`, and is dropped before the endpoint's path is matched. When several tenants match, a path prefix wins from a host name alone. A deployment with a single tenant can leave `match` out: every request is then for that tenant. With several tenants, each needs a `match`, and SPieGeL refuses a configuration in which one has none. A tenant's endpoints are thus the same in every set-up.

7. **Every URL that SPieGeL sends comes from the tenant's `base`,** its public address: `Location`, `Link`, `Content-Location` and links in HTML. An internal prefix or host name never appears in them.

8. **Endpoints are registered as Spring MVC routes at start-up** (approach A), by the web adapter, from the configuration that `spiegel-bootstrap` gives it. Each kind has its own controller class, with one instance per endpoint. A custom `RequestCondition` holds the tenant.

9. **Spring's rule of precedence applies:** the template with the fewest variables wins, then the longest, and a template that ends in a multi-segment variable (`{*path}`) comes after all others. A format suffix, such as `.ttl`, is taken off the path before it is matched, but only for document and redirect endpoints; the other kinds are matched on the path as sent, so that a static file such as `/context/v3.jsonld` keeps its name. SPieGeL checks at start-up that no two endpoints of a tenant can match the same path with equal precedence, and refuses the configuration otherwise.

10. **Data sources are configured once, at the top level,** and can be shared between tenants. An endpoint names the one it uses, or uses its tenant's `default-data-source`.

11. **The `Resource` that the web adapter passes to the core identifies the resource by `namespace`, `pad` and `localid`,** as it does today. This is an abstraction of the core: it knows no URI templates, and the parts mean the same whatever the URI policy is. Together they are the resource's URI, `namespace` + `pad` + `/` + `localid`. The web adapter fills in the endpoint's resource URI template and splits the result:
    - `namespace` is the scheme and host;
    - `localid` is what follows the last `/` of the path, with the query and fragment, if any;
    - `pad` is the path in between, without the last `/`; it may be empty.

    | Resource URI | `namespace` | `pad` | `localid` |
    |---|---|---|---|
    | `https://data.imjv.example/id/emissie/5` | `https://data.imjv.example` | `/id/emissie` | `5` |
    | `https://data.imjv.example/ns/cbb` | `https://data.imjv.example` | `/ns` | `cbb` |
    | `https://data.imjv.example/eli/besluit/2026/1` | `https://data.imjv.example` | `/eli/besluit/2026` | `1` |
    | `https://other.example/emissie/5#id` | `https://other.example` | `/emissie` | `5#id` |

    Next to these, the `Resource` holds the URI of its document, whether the document's fragments are included, the values of the template's variables, and an opaque key of the endpoint. The variables can fill placeholders in the endpoint's configuration and can be bound into its queries, as terms and never as text (NFR-SEC-04). The core passes the key on without interpreting it. It is the route key of [ADR 0029](0029-route-resources-to-repositories-outside-the-core.md), and lets the SPARQL adapter find the queries. The key replaces the experimental `resourceType` and `configid` in `SpResource`.

12. **The cache key holds the endpoint** next to the resource's `namespace`, `pad` and `localid`, the profile and the access level ([ADR 0020](0020-cache-key-and-entity-tag.md)), because two endpoints can describe the same resource with different queries.

13. **Defaults follow the Flemish URI standard.** A tenant that configures no endpoints gets a redirect from `/id/{concept}/{id}` to `/doc/{concept}/{id}`, the matching document endpoint, a SPARQL endpoint at `/sparql` and a page at `/`. As soon as it configures one endpoint, only the configured endpoints exist.

A sketch:

```yaml
spiegel:
  data-sources:                      # shared by all tenants
    imjv-store:
      kind: sparql
      credential-key: imjv-public
  tenants:
    imjv:
      base: https://data.imjv.example
      match:
        path-prefix: /imjv           # or host: data.imjv.example
      default-data-source: imjv-store
      endpoints:
        thing:                       # leave out when the proxy answers the 303
          kind: redirect
          path: /id/{concept}/{id}
          location: /doc/{concept}/{id}
        description:
          kind: document
          path: /doc/{concept}/{id}
          resource: "{base}/id/{concept}/{id}"
        emissie:                     # a more specific template, with its own queries
          kind: document
          path: "/doc/emissie/{id:[0-9]+}"
          resource: "{base}/id/emissie/{id}"
          default-profile: full
          profiles:
            full:
              queries:
                - |
                  CONSTRUCT { ?resource ?p ?o }
                  WHERE { ?resource ?p ?o }
                - |                  # incoming relations
                  CONSTRUCT { ?s ?p ?resource }
                  WHERE { ?s ?p ?resource }
            summary:
              queries:
                - |
                  CONSTRUCT { ?resource a ?type }
                  WHERE { ?resource a ?type }
        vocabulary:
          kind: document
          path: /ns/{model}
          resource: "{base}/id/ontology/{model}"   # the ontology itself
          describes: document-and-fragments        # and /ns/{model} with its terms
        ontology:
          kind: redirect
          path: /id/ontology/{model}
          location: /ns/{model}
        sparql:
          kind: sparql
          path: /sparql
        contexts:
          kind: static
          path: "/context/{*file}"
          location: contexts/
```

A request in this set-up:

```mermaid
flowchart LR
    C[Client] -->|"https://data.imjv.example/doc/emissie/5"| P[Reverse proxy]
    P -->|"/imjv/doc/emissie/5"| T["Tenant imjv<br/>(prefix dropped)"]
    T -->|"/doc/emissie/5"| E["Endpoint emissie<br/>kind: document"]
    E -->|"resource: https://data.imjv.example/id/emissie/5"| D[(imjv-store)]
```

## Consequences

- One artefact serves any URI policy. A new pattern, host or kind of proxy is a change of configuration.
- The `/id/` and `/doc/` pair, `ns` pages (FR-URI-03), Skolem IRIs (FR-URI-04) and ELI paths (FR-URI-05) are configurations of one mechanism instead of separate features.
- The tenant configuration no longer depends on the infrastructure. Only `match` and `base` do, and both can be overridden per environment.
- SPieGeL cannot see whether a proxy answers the redirects that it leaves out. Whoever configures the deployment has to check that (FR-URI-02).
- A resource type no longer inherits from the generic template. What endpoints share is set on the tenant or in the shared defaults; an endpoint names what differs.
- The core adds `foaf:primaryTopic` and `foaf:page` (FR-URI-07) from the two URIs in the `Resource`. When they are the same, as for an ELI path, there is nothing to add. In a document with its fragments, `foaf:primaryTopic` points to the resource of the template, not to each fragment; terms keep their own `rdfs:isDefinedBy`.
- **SPieGeL cannot answer for a single fragment,** because it never sees which one was asked for. A term that does not exist gives the document with `200`, not `404`, and a term that moved or was removed cannot have its own `301` or `410` (FR-URI-08, FR-URI-10). A withdrawn term stays in the document, with its status and its successor (FR-URI-09).
- In HTML, the page has an anchor for each fragment, an element whose `id` is the fragment, so that the browser itself goes to the term (FR-URI-03).
- A vocabulary in one document can be large. Where it passes the ceiling, the description is incomplete and says so; the tenant then raises the ceiling for that data or publishes the terms under URIs of their own.
- A value that does not match a variable's pattern can still match a wider template. A tenant that wants `404` for `/doc/emissie/abc` gives the generic template a pattern that excludes `emissie`.
- A tenant with ELI paths under `/eli/{*path}` cannot also have a template as wide as `/{one}/{two}`, which would take the ELI paths with two segments.
- The start-up check for overlaps, the raw path values and the tenant condition are code of our own, and need tests.
- The split of a resource's URI loses nothing, so an outbound adapter can always rebuild it. One that does not speak RDF can use the parts by themselves, for example `localid` as a key.
- The code does not follow this decision yet: `ResourceController` catches every path, and `SpResource` lacks the document's URI, the choice about fragments and the endpoint's key.
- This decision amends ADRs 0006, 0009, 0020, 0022, 0028 and 0029, and changes feature 001. The earlier plan of that feature is withdrawn; a new one is written before it is built.

## Amendment (tech-uri residual follow-up, `fa61b8a`)

Decision 11's split is now implemented lossless by construction, in one shared helper
(`ResourceUriTemplates.split`) used by all three split sites, where the three sites previously each
rolled their own arithmetic and deviated from this decision's text in two ways:

- `localid` was taken from the raw string after its last `/`, not from the path as this decision
  specifies, so a `/` inside the query or fragment truncated it; it is now what follows the last
  `/` of the path, with the query and fragment, exactly as decided.
- `namespace` was the scheme and host, which drops a port; the decision's losslessness clause
  ("together they are the resource's URI, `namespace` + `pad` + `/` + `localid`") prevails over its
  "scheme and host" wording, which predates port-bearing bases, so `namespace` is now the scheme and
  the authority as sent, port included. **Deliberate reading, recorded per repository convention.**
  For the port-less, userinfo-less URIs of every existing configuration the namespace is
  byte-identical to before; only port-bearing resource URIs change, and they were reconstructed
  incorrectly before.

A URI without a path slash (a bare authority) cannot be represented — the reconstruction always
inserts the `/` before the `localid` — and is refused: client-controlled values upstream with 400
(`NO_PATH`, ADR 0121), a trusted template that produces one as a misconfiguration (500).

## Amendment (raw PATH_TEMPLATE fill for simple whole-segment placeholders, approved and narrowed 2026-12-25)

Decision 3 already requires the resource URI to be built from the path as sent, still
percent-encoded. The product owner approved on 2026-12-25 fixing the implementation — the
decision's text stands — and **narrowed that approval the same day** to this exact scope. An
earlier, broader amendment of this section (raw values for every variable in one substitution pass
over the original template) is **withdrawn and replaced** by this text; no hybrid matcher is
introduced or shipped, and no new refusal for multi-capture shapes is claimed.

**Scope.** The `PATH_TEMPLATE` raw filling (`ResourceUriTemplates.fillResourceUri`, the resolver of
[ADR 0121](0121-alternative-resource-uri-resolvers-design.md)) is approved **only for clear
whole-segment, single-capture placeholders** such as `{concept}`, `{id}` and `{id:[0-9]+}`.
Complex forms — `{a}-{b}`, `{*path}` and all other complex shapes — remain **byte-identical to the
legacy decoded behaviour**, as an explicit documented residual (ADR 0115's residual c stays open
for them), not as a silently closed one.

**Design wording of the approved fix:**

- the successful **decoded route match is authoritative**;
- raw request-path segments are aligned with the decoded route segments **by position and by
  decoded content**;
- the original raw segments are captured **verbatim** for the approved simple whole-segment
  variables;
- matrix suffixes are handled **identically to the decoded route capture**.

**Guards.** **No new 400/refusal class**, and **no silent decoded fallback** for an approved simple
shape when raw alignment fails; if alignment cannot be proven without a new refusal, that is a
blocker to report, not to ship. Alignment can fail when a raw segment's decoding changes the
segment structure (for example an encoded `/`), so that raw and decoded segmentations diverge —
that case must be proven covered or reported as a blocker.

**Raw-spelling impact.** For the approved simple shapes the filled resource URI keeps the raw
spelling of the segment, so an encoded unreserved (`%41`), UTF-8 octets (`%C3%A9`) and hex case
(`%3f` versus `%3F`) can change the resource URI string, the `namespace`/`pad`/`localid` split,
cache keys, ETags and spelling-sensitive comparisons. The `URI_PARAMETER` resolver is unchanged.

**Final parent-verified evidence (working tree based on HEAD `a71a702`).** At verification time,
the narrowed fix was present in the uncommitted working tree on top of HEAD `a71a702`. Focused Maven reactor at 2026-12-25T16:41:08+01:00: 352 tests, 0 failures, 0
errors, BUILD SUCCESS. Full offline Java 21 reactor finished 2026-12-25T16:44:18+01:00: BUILD
SUCCESS, independently summed from all 198 current TEST-*.xml report headers: 1,942 tests, 0
failures, 0 errors, 16 skipped (REST module 1,088; bootstrap 383, of which 9 skipped). The URI
worker's direct JUnit evidence remains DIRECT only, not parent reactor proof (latest 61/61). The
final independent uri-fill-reviewer (turn 11) confirmed: "CONFIRMED — the last MEDIUM is closed"
and "REQUEST-BACKED APPROVED SIMPLE SHAPES: NO BLOCKERS / NO HIGH / NO MEDIUM beyond the
documented residuals."

**Documented residuals that remain open** — the reviewer's "beyond the documented residuals"; none
is claimed closed by this evidence: the custom-parser/optional-trailing congruence (a path-match
parser with optional trailing separators is not covered without the same parser injected or
separate congruence tests); interior duplicate separators (aligned by position and decoded content,
pinned only by the listed tests, not exhaustively probed); matrix-only empty segments (aligned
through `valueToMatch`); empty-capture regexes such as `{id:}` (rejected by Spring's own parser);
the non-exhaustive 19-sample `valueToMatch` differential; the intentional direct/complex/no-capture
legacy branches (direct invocation keeps the legacy fill where complexity is proven — there is no
universal direct-call rule); and the unmeasured reachability through request wrappers, firewalls,
connectors, Tomcat encoded-solidus/reverse-solidus overrides and the security-auto-configured
shipped filter chain (deployment-specific mitigations, not the fix). The scope residual stands
alongside them: complex forms keep the legacy decoded behaviour byte-identical. This evidence
claims no raw-byte identity beyond the approved simple shapes and no universal direct-call
behaviour on every stack.
