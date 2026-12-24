# The editor island build tooling (feature 096, phase 1)

This directory holds the **source** of the SPARQL editor island and the exact commands to rebuild
its vendored bundle. It is not part of the Maven build — SPieGeL has no front-end build
infrastructure, and the vendored file is committed as-is, like any other pinned dependency
(ADR 0124, decision 6). Updating the pin is a deliberate change, reviewed like any dependency
update.

## Layout

- `src/sparql-editor-island.js` — the island source SPieGeL owns: the `/sparql` editor upgrade
  (CodeMirror 6 in a shadow root, prefix insertion, example filling, Esc-then-Tab escape hatch)
  and the `/editor` wiring extracted from that page's former inline script.
- `build.sh` — the reproducible build: pinned `npm install` plus one `esbuild` bundle command.
- `package.json` — the pinned library versions (documentation of the pin; the exact versions the
  phase-1 bundle was built and measured with are also recorded in the vendored `NOTICE.txt` and
  in the library spike report, `docs/analysis/04-landscape/sparql-editor-library-spike.md`).

## Rebuilding the vendored file

Run in a throwaway directory with npm registry access:

```sh
sh build.sh /tmp/editor-island-out
```

Then copy the output to
`spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest/src/main/resources/editor-island/1.0.0/`,
update the `NOTICE.txt` next to it (bundled versions, licences, bundle size), and bump
`EditorIsland.VERSION` in `spiegel-adapter-in-rest` when the bundle changes — the version sits in
the script URL, so a changed bundle must change the URL (immutable caching).

Per the library spike's RP-10, any version update invalidates the spike's measurements (bundle
size, style content, keymap behaviour): re-run the spike probes before merging an update.
