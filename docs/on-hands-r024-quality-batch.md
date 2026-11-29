# r024 quality improvement batch

Baseline: `5b6a46ec5c6a208415de6728090a76739e48e0aa` (r023).
Authorization: continue independent development, integrate one verified batch,
and improve the existing ten-perspective assessment toward 90+.

## Frozen scope and acceptance criteria

These criteria were recorded before the corresponding production edits.
The unchanged review rubric is task completion 30, usability 25, reliability 20,
resource/performance design 15 and privacy 10. Source readiness is distinct from
physical-device results and from the ten independent final release reviews.

| Scope | A: valid path | B: boundaries / failure | C: integration / preservation |
| --- | --- | --- | --- |
| Code artifact review | Edit an isolated copy, explicitly review a bounded diff and export exactly that reviewed UTF-8 draft | Empty, oversized, malformed Unicode and invalid strict JSON are refused; every edit invalidates approval | Original chat/project text stays unchanged; no source execution; paused/detached UI discards stale callbacks |
| Structured branch result | Review 1–8 named scalar fields and exact string/boolean or bounded decimal equality/ranges | Missing/extra/duplicate fields, coercion, nesting, malformed/truncated output and failed criteria cannot pass | Expected values stay out of the model prompt; retained output reuses the same predicate and plan identity; legacy modes stay compatible |
| Deep screen action groups | Group 14 secondary actions (13 previously always visible, one conditional) under at most 3 accessible disclosure headers | Hidden/background actions cannot dispatch; busy/reward/modal guards stay active | All 14 routes remain attached once; primary analysis, resume, source inspection, question, viewer and read-aloud remain visible; partial reports and uncertain-save recovery remain discoverable |
| Benchmark admission | Parse complete CPU NDJSON and llama completion SSE using exact numeric tokens and authoritative completion | Reject coerced counts/content, fractional counts, duplicate keys/completion, malformed UTF-8, missing timings, incomplete events, unreasonable durations, cancellation and bounded-stream overflow | Production benchmark uses the tested parser; keep model/runtime identity, warmup/three-pass sampling, resource/thermal/peer checks and automatic-route thresholds unchanged |

The benchmark acceptance KPI is accurate admission and refusal, not a claimed
speed, RAM, thermal or energy improvement. JSON syntax review is not semantic
code correctness. Structured result checks are not factual/source verification
or proof that an external action occurred. Disclosure counts are structural
evidence, not a measured touch or accessibility usability score.

## Integration gates

One root writer prepares the cumulative tree. Register the new host fixtures and
exact source paths without broadening unrelated assertions or release gates.
Require exact-commit FAST and FULL, all six required jobs, current artifact
receipts and compatibility reports before promotion. Revalidate the official
push. Keep automation paused, physical Android tests last, and main/release/
production ads/Play distribution unchanged.

## Results

Independent implementation is integrated locally. Cross-review found and repaired
two concrete integration edges: modal dismissal could leave disclosure headers
disabled, and long exact numeric checks could admit a result contract that could
not fit the output cap. The existing click-time modal/focus checks remain active.
The approved budget refinement admits only contracts whose compact canonical
valid result (using each range's lower bound and plain decimal representation)
fits within 1,600 characters. This is a conservative admission policy; a shorter
alternative representation is not an exemption.

Code-review opening and callbacks also check that their source anchor is shown;
hidden/disabled/background controls cannot dispatch actions. The editor remains
temporary: entering the external document picker closes it, and canceling that
picker does not restore the draft. This is an explicit usability limitation.

Local host validation: code review 124, structured gate 95, benchmark protocol 96,
strict legacy JSON 589, reviewed execution 76, retained branch 51 and draft form
26 assertions. These are assertions, not independent scenarios or reviewers.
Five locale sets have 1,535 matching keys and matching format signatures.
The code editor uses existing bounded diff and immutable export implementations.
No source execution, network permission, dependency, native engine, entitlement,
production-ad setting or final release gate was added or relaxed.

Exact SHA CI and final reassessment are pending. No score increase is recorded yet.
