# v0.2 stage 1 shared SYNTHETIC fixtures

Authoritative semantics: docs/v2/integration/28 and29. These fixtures test input structure, hashes, time and references, not solver readiness or authorization. F01/result-feasible.json is a hand-authored result, not solver evidence. F04 checks cross-location references only; forcing a station by solving is deferred. Source/policy status labels never grant approval. No production fallback.

manifest.json records expected status/code, raw hash and both-language responsibility. canonical vectors use UTF-16 key sorting; no Unicode normalization. Malformed JSON cases intentionally remain malformed. All fixture purposes and hash scopes are explicit in manifest; result schema supports the stage-1 null-failure/empty-issues diagnostic subset only, unsupported extensions must be rejected rather than accepted.

## Stage1 support boundary

The schema files provide closed fields/types; runtime profile checks additionally enforce version, capabilities, references and hashes. Runtime classpath schema copies must be byte-identical (Java test enforced). Input parser success is STRUCTURALLY_VALID_DRAFT in fixture metadata, never solver readiness or an approval. `SyntheticSelectionEvidence` is an explicit non-wire Java test port, unavailable by default. Harness metadata `syntheticSelectionEvidence` is NOT part of the input and cannot confer production trust.

The output decoder covers the example shape and null objective without an incumbent; `readResult(bytes,input)` checks basic original metadata, baseRevision and assignment FK binding only. Non-null failure payloads, nonempty issues/violations and terminationEvidence objects are intentionally not admitted by the stage1 schema: their complete wire shapes need joint confirmation before extending this subset. Do not turn them into made-up objects or falsely accepted successful results. Full feasibility, live version checks, dynamic rescheduling and publishing are not implemented.

F01-F04/F13-F15/F17/F22/F28 are partial family implementations (30 input subcases, 4 canonical vectors, one hand-authored feasible result). Other families and solver station-forcing remain deferred. No F31/F32 is invented.

## First cross-language repair

The 30 original inputs remain byte-identical to 2f38ee9 Git blobs, not to CRLF-converted old worktrees. Twenty new subcases bring inputs to50. `.gitattributes` freezes exact bytes; rawSha256 is SHA256 of bytes without normalization, distinct from canonical hashes or Git object IDs. `artifacts` inventories every file except manifest itself. Runtime schema mirrors are also pinned -text.

See28 section11 for the final status/evidence, exact L/U, missing candidate classification, nullable scenarioId, Unicode scalar/blank/control rules and contractCode table. JCS remains lossless and retains the original4 golden vectors; rejecting control characters in wire-domain values does not change the canonicalizer. Synthetic wire acceptance never means source trust, scheduling authorization or publication.
