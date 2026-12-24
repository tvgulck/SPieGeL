// SPieGeL feature 096, phase 1 — the SPARQL editor island (ADR 0124, spec 096).
//
// One external, version-pinned file served from SPieGeL's own host through the existing static
// endpoint machinery (see EditorIsland in spiegel-adapter-in-rest). It progressively enhances the
// two server-rendered editor pages:
//   - /sparql: the query textarea becomes a CodeMirror 6 editor inside a shadow root — the CSP
//     mitigation the library spike measured (style-mod then uses constructed stylesheets, so no
//     <style> element and no inline style exists anywhere under the strict policy) — with prefix
//     insertion and example filling from the page's inert JSON data blocks;
//   - /editor: this file replaces the inline wiring script of features 052/055 (example filling,
//     the Comunica run, results rendering into the existing aria-live region). The textarea stays
//     a plain textarea in phase 1; its CodeMirror upgrade belongs to phase 2 (ADR 0124,
//     decision 10).
//
// The no-JavaScript form is untouched: every control this script wires is server-rendered hidden
// and only revealed here, and the underlying textarea keeps its value, so a normal form
// submission still carries the query. Prefixes and examples come from the page model — no extra
// endpoint fetches (NFR-OPS-08).
//
// Keyboard: Tab indents (indentWithTab) — the trap the Flux team raised — and CodeMirror 6's
// native Escape handler opens a two-second tab-focus mode, so Escape then Tab (or Shift+Tab)
// moves focus out of the editor (WCAG 2.1.2). The page documents this next to the editor.
//
// Build: see build.sh next to this file. The bundled library versions and their licences are
// recorded in the NOTICE.txt that travels with the vendored file.
import { EditorState } from '@codemirror/state';
import {
  EditorView,
  keymap,
  highlightSpecialChars,
  drawSelection,
  highlightActiveLine,
  lineNumbers,
} from '@codemirror/view';
import { defaultKeymap, history, historyKeymap, indentWithTab } from '@codemirror/commands';
import { StreamLanguage, syntaxHighlighting, defaultHighlightStyle } from '@codemirror/language';
import { sparql } from '@codemirror/legacy-modes/mode/sparql';
import { getBindingsStream, normalizeBinding } from './comunica-result.mjs';

function readJsonBlock(id) {
  const el = document.getElementById(id);
  if (!el) return null;
  try {
    return JSON.parse(el.textContent);
  } catch (e) {
    return null;
  }
}

// --- /sparql: the editor island --------------------------------------------------------

function mountSparqlIsland() {
  const textarea = document.getElementById('query');
  const label = document.getElementById('query-label');
  const help = document.getElementById('editor-help');
  if (!textarea || !label || !help) return;

  // The shadow host takes the textarea's place inside the form. The visible label and the
  // escape-hatch help move into the same shadow tree (moved, not copied), so the editor's
  // aria-labelledby/aria-describedby resolve within one tree — ID references do not cross a
  // shadow boundary. The accessible name is the visible label's bundle-sourced text (AC-5.1).
  const host = document.createElement('div');
  host.id = 'editor-island-host';
  textarea.parentNode.insertBefore(host, textarea);
  const shadow = host.attachShadow({ mode: 'open' });

  const editorMount = document.createElement('div');
  shadow.appendChild(label);
  shadow.appendChild(editorMount);
  shadow.appendChild(help);
  help.hidden = false;

  const view = new EditorView({
    state: EditorState.create({
      doc: textarea.value,
      extensions: [
        lineNumbers(),
        highlightActiveLine(),
        highlightSpecialChars(),
        history(),
        drawSelection(),
        EditorState.tabSize.of(4),
        StreamLanguage.define(sparql),
        syntaxHighlighting(defaultHighlightStyle),
        // Tab indents; CodeMirror 6's native Escape handler then opens the tab-focus mode that
        // lets the next Tab move focus out (WCAG 2.1.2) — measured by the library spike in
        // both browsers.
        keymap.of([...defaultKeymap, ...historyKeymap, indentWithTab]),
        EditorView.contentAttributes.of({
          'aria-labelledby': 'query-label',
          'aria-describedby': 'editor-help',
        }),
        EditorView.updateListener.of((update) => {
          if (update.docChanged) {
            // Keep the underlying form control's value in sync so a normal form submission
            // still carries the query (AC-2.2, AC-7.1).
            textarea.value = update.state.doc.toString();
          }
        }),
      ],
    }),
    parent: editorMount,
  });

  // The island chrome styles travel as a constructed stylesheet appended to the shadow root:
  // allowed under the strict CSP (no <style> element, no style attribute anywhere), and appended
  // so the editor library's own adopted sheets are preserved.
  const styles = new CSSStyleSheet();
  styles.replaceSync(`
    label { display: block; font-weight: bold; margin-bottom: 0.25rem; }
    .cm-editor { border: 1px solid #888; border-radius: 2px; }
    .cm-editor.cm-focused { outline: 2px solid #005fcc; }
    .cm-scroller { font-family: monospace; line-height: 1.5; }
    #editor-help { font-size: 0.9rem; color: #444; }
  `);
  shadow.adoptedStyleSheets = [...shadow.adoptedStyleSheets, styles];

  // Hide the textarea only now that the editor exists (progressive enhancement, AC-2.5).
  textarea.hidden = true;

  // Prefix insertion from the page model (AC-2.3). The control is server-rendered hidden and
  // exists only when the tenant configured prefixes; reveal and wire it here.
  const prefixButton = document.getElementById('insert-prefixes');
  const prefixesData = document.getElementById('prefixes-data');
  if (prefixButton && prefixesData) {
    prefixButton.hidden = false;
    prefixButton.addEventListener('click', () => {
      const prefixes = readJsonBlock('prefixes-data') || [];
      const text = prefixes.map((p) => p.line).join('\n') + '\n';
      view.dispatch({
        changes: { from: 0, insert: text },
        selection: { anchor: text.length },
        scrollIntoView: true,
      });
      view.focus();
    });
  }

  // Example filling from the page model, without a page reload (AC-2.4). The server-rendered
  // links remain the no-JavaScript path.
  const examples = readJsonBlock('example-queries') || [];
  document.querySelectorAll('#examples a[data-example]').forEach((link) => {
    link.addEventListener('click', (event) => {
      event.preventDefault();
      const example = examples[Number(link.getAttribute('data-example'))];
      if (!example) return;
      view.dispatch({
        changes: { from: 0, to: view.state.doc.length, insert: example.query },
        selection: { anchor: 0 },
        scrollIntoView: true,
      });
      view.focus();
    });
  });
}

// --- /editor: the extracted Comunica wiring ---------------------------------------------

// The behaviour of the inline script of features 052/055, moved here (ADR 0112, decision 4 keeps
// its strings fixed): example filling, the Comunica run and the results rendering into the existing
// aria-live region. The small result adapter also supports the pinned Comunica 5 API and its RDF
// Variable keys; the real-QLever verification that required this is recorded in ADR 0124.
function wireEditorPage() {
  const form = document.getElementById('editor-form');
  const textarea = document.getElementById('query');
  const status = document.getElementById('results-status');
  const table = document.getElementById('results-table');
  const head = document.getElementById('results-head');
  const body = document.getElementById('results-body');
  if (!form || !textarea || !status || !table || !head || !body) return;

  const sources = readJsonBlock('sources') || [];

  // The inline onsubmit="return false;" of features 052/055 moves here: an inline event-handler
  // attribute cannot survive the strict CSP (AC-3.2).
  form.addEventListener('submit', (event) => event.preventDefault());

  const exampleData = document.getElementById('example-queries');
  if (exampleData) {
    const examples = JSON.parse(exampleData.textContent);
    document.querySelectorAll('#examples a[data-example]').forEach((link) => {
      link.addEventListener('click', (event) => {
        event.preventDefault();
        const example = examples[Number(link.getAttribute('data-example'))];
        if (example) {
          textarea.value = example.query;
        }
      });
    });
  }

  function renderBindings(bindings) {
    const vars = [];
    bindings.forEach((b) => {
      b.forEach((value, key) => {
        if (vars.indexOf(key) < 0) {
          vars.push(key);
        }
      });
    });
    head.innerHTML = '';
    vars.forEach((v) => {
      const th = document.createElement('th');
      th.textContent = '?' + v;
      head.appendChild(th);
    });
    body.innerHTML = '';
    bindings.forEach((b) => {
      const tr = document.createElement('tr');
      vars.forEach((v) => {
        const td = document.createElement('td');
        const term = b.get(v);
        if (term) {
          if (term.termType === 'NamedNode') {
            const a = document.createElement('a');
            a.href = term.value;
            a.textContent = term.value;
            td.appendChild(a);
          } else {
            td.textContent = term.value;
          }
        }
        tr.appendChild(td);
      });
      body.appendChild(tr);
    });
    table.hidden = false;
    status.textContent = bindings.length + ' result(s).';
  }

  document.getElementById('run').addEventListener('click', () => {
    const query = textarea.value;
    status.textContent = 'Running…';
    table.hidden = true;
    try {
      const engine = new Comunica.QueryEngine();
      engine
        .query(query, { sources: sources })
        .then(async (result) => {
          const stream = await getBindingsStream(result);
          if (!stream) {
            status.textContent = 'Only SELECT queries are shown in this phase.';
            return;
          }
          const bindings = [];
          stream.on('data', (b) => bindings.push(normalizeBinding(b)));
          stream.on('end', () => renderBindings(bindings));
          stream.on('error', (e) => {
            status.textContent = 'Error: ' + e.message;
          });
        })
        .catch((e) => {
          status.textContent = 'Error: ' + e.message;
        });
    } catch (e) {
      status.textContent = 'Error: ' + e.message;
    }
  });
}

// One pinned file serves both pages; the markup says which one this is.
if (document.getElementById('editor-form')) {
  wireEditorPage();
} else {
  mountSparqlIsland();
}
