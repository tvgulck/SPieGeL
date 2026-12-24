// Compatibility boundary for the pinned Comunica browser engine (feature 096 hotfix).
//
// Comunica releases expose either final results with `resultType` and `execute()` or the older
// `type` and `bindingsStream` shape. Bindings can also be keyed by RDF Variable objects instead of
// strings. Keeping both adaptations here lets the island rendering code use one stable contract.

/** Returns the result kind across the supported Comunica result shapes. */
export function getResultType(result) {
  return result.resultType ?? result.type;
}

/**
 * Returns the bindings stream for a SELECT result, or null for another query result kind.
 * Non-SELECT results are deliberately not executed: the island only renders SELECT bindings.
 */
export async function getBindingsStream(result) {
  if (getResultType(result) !== 'bindings') return null;
  if (typeof result.execute === 'function') return await result.execute();
  return result.bindingsStream;
}

/** Converts a Comunica bindings map to a map keyed by stable SPARQL variable names. */
export function normalizeBinding(binding) {
  const normalized = new Map();
  binding.forEach((value, key) => {
    normalized.set(typeof key === 'string' ? key : key.value, value);
  });
  return normalized;
}
