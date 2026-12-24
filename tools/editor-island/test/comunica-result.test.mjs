import test from 'node:test';
import assert from 'node:assert/strict';

import {
  getBindingsStream,
  getResultType,
  normalizeBinding,
} from '../src/comunica-result.mjs';

test('reads the Comunica 5 final bindings result through execute()', async () => {
  const stream = { name: 'bindings-stream' };
  let executions = 0;
  const result = {
    resultType: 'bindings',
    execute: async () => {
      executions += 1;
      return stream;
    },
  };

  assert.equal(await getBindingsStream(result), stream);
  assert.equal(executions, 1);
});

test('keeps the legacy bindingsStream result shape working', async () => {
  const stream = { name: 'legacy-stream' };
  const result = { type: 'bindings', bindingsStream: stream };

  assert.equal(await getBindingsStream(result), stream);
});

test('does not execute a non-SELECT result', async () => {
  let executions = 0;
  const result = {
    resultType: 'boolean',
    execute: async () => {
      executions += 1;
      return true;
    },
  };

  assert.equal(await getBindingsStream(result), null);
  assert.equal(executions, 0);
});

test('normalizes RDF variable keys to stable column names across rows', () => {
  const term42 = { termType: 'NamedNode', value: 'http://example.org/42' };
  const label42 = { termType: 'Literal', value: 'Organisatie 42' };
  const term43 = { termType: 'NamedNode', value: 'http://example.org/43' };
  const first = normalizeBinding(new Map([
    [{ termType: 'Variable', value: 's' }, term42],
    [{ termType: 'Variable', value: 'label' }, label42],
  ]));
  const second = normalizeBinding(new Map([
    [{ termType: 'Variable', value: 's' }, term43],
    [{ termType: 'Variable', value: 'label' }, { termType: 'Literal', value: 'Organisatie 43' }],
  ]));

  assert.deepEqual([...first.keys()], ['s', 'label']);
  assert.deepEqual([...second.keys()], ['s', 'label']);
  assert.equal(first.get('s'), term42);
  assert.equal(first.get('label'), label42);
  assert.equal(second.get('s'), term43);
});

test('preserves string keys used by older Comunica bindings', () => {
  const term = { termType: 'Literal', value: '42' };
  const binding = normalizeBinding(new Map([['count', term]]));

  assert.deepEqual([...binding.keys()], ['count']);
  assert.equal(binding.get('count'), term);
});

test('reads the result kind from either supported shape', () => {
  assert.equal(getResultType({ resultType: 'bindings', type: 'quads' }), 'bindings');
  assert.equal(getResultType({ type: 'boolean' }), 'boolean');
});

test('propagates an execute() rejection to the island error handler', async () => {
  const failure = new Error('backend failed');
  const result = {
    resultType: 'bindings',
    execute: async () => {
      throw failure;
    },
  };

  await assert.rejects(getBindingsStream(result), (error) => error === failure);
});
