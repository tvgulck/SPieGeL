#!/bin/sh
# SPieGeL feature 096, phase 1 — build of the vendored editor island bundle.
#
# The Maven build does not run this script: the vendored file is committed as-is, like any other
# pinned dependency, and updating the pin is a deliberate change. This script records the exact
# commands to reproduce the bundle from the source in src/ and the pinned versions in
# package.json. Run it in a throwaway directory with network access to the npm registry:
#
#   sh build.sh /path/to/output/directory
#
# The output directory receives sparql-editor-island.js; copy it to
# spiegel-adapter/spiegel-adapter-in/spiegel-adapter-in-rest/src/main/resources/editor-island/1.0.1/
# together with an updated NOTICE.txt (see README.md), and bump EditorIsland.VERSION when the
# bundle changes.
set -e
cd "$(dirname "$0")"
OUT="${1:?usage: sh build.sh <output-directory>}"

# Pinned toolchain and library versions (see package.json; the versions the phase-1 pin was
# built and measured with are recorded in NOTICE.txt and in the library spike report,
# docs/analysis/04-landscape/sparql-editor-library-spike.md).
npm install --no-audit --no-fund --ignore-scripts

# One self-hosted file: bundle, minify, IIFE, ES2022 — the same shape the library spike measured.
# --charset=utf8 keeps the extracted wiring strings (e.g. 'Running…') as their real UTF-8
# characters in the vendored file; the runtime string values are identical either way.
npx esbuild src/sparql-editor-island.js \
  --bundle --minify --format=iife --target=es2022 --charset=utf8 \
  --banner:js="/* SPieGeL editor island 1.0.1 — CodeMirror 6 (MIT) and bundled dependencies; see NOTICE.txt next to this file. Built from tools/editor-island/src/sparql-editor-island.js. */" \
  --outfile="$OUT/sparql-editor-island.js"

wc -c "$OUT/sparql-editor-island.js"
gzip -9 -c "$OUT/sparql-editor-island.js" | wc -c
