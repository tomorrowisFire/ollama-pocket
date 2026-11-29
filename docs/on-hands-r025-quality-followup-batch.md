# r025 quality follow-up batch

Parent candidate: `b8d47aa42239692ea81d9d5270e8652181fd3c4a` (r024).
The official branch remains r023 until this cumulative batch is verified.
The user authorized independent development, one batch integration and work
toward 90+. Scores must continue to reflect evidence, not the target number.

## r024 verified checkpoint

Exact validation FAST `46223575683` and FULL `46223575641` passed all six
required jobs. CI ran the new fixtures with actual `javac --release 17`.
The APK, unsigned QA AAB and compatibility-audit receipts all match the parent
SHA, have nonzero size and were unexpired when checked. Audit artifact
`15294868591` matched SHA-256
`c5c7765c71a90a84d6f939e540de55b4be559ec3a39b42e958b3b206d43f5a29`;
its commit, APK/AAB JSON PASS reports and `APK=0 AAB=0 ZIPALIGN=0` were verified.

The fixed-rubric source assessment moved from r023 84.9 to r024 86.6 average:
A86, B89, C87, D88, E84, F86, G84, H87, I86, J89. These are provisional AI
source/design assessments, not ten independent actual-user reviews. CI success
does not establish usability, factual accuracy or measured device performance.

## Scope and A/B/C criteria recorded before production edits

Each isolated owner recorded its detailed KPI in scratch before editing.
This document consolidates those records for cumulative integration.

| Scope | A: useful path | B: boundary | C: integration and preservation |
| --- | --- | --- | --- |
| Code export recovery | Explicit recovery of original plus draft after the app's own picker cancellation or failed write; fresh review required | One request, at most five minutes in memory; stale/foreign/duplicate callbacks, expiry, owner/context loss and unrelated pauses cannot restore | No URI storage/reuse or automatic retry/write; successful close of provider stream discards recovery; general editing background policy stays closed |
| Structured result form | Six scalar authoring tasks without writing JSON; advanced JSON remains an explicit option | Existing gate remains authoritative for all 12 field/number/output/request boundary groups | Preserve raw no-op spec and plan identity, numeric lexemes and string whitespace; edits require new review; never inject expected values into model request |
| Voice readiness | Selected-language installation/candidate state and cause-specific explicit recovery | One check, 15-second initialization window, 16 classified readiness cases; no full model loading/hash/playback during inspection | Hant/Hans remain distinct; no network fallback, download, recording or automatic settings changes; stale/paused/changed-source checks cannot publish |
| Cloud request lifecycle | One reviewed route/rate snapshot, one worker dispatch and one accounting completion | Before-send cancellation/rejected scheduling records no dispatched request; after-dispatch cancellation records unknown usage once | Keep existing target/key/prompt/model/context/budget review and serial guards; use actual CloudApi stream writer/parser with fake HTTP, actual ledger and history in host fixtures |
| Local context preview | Show actual selected local messages plus current draft, selected turns, excluded stored message count and characters | Reuse LocalChatTurns selection and raw admission/trim; retain 15-pair/48,000-character limits; bounded Unicode and orphan cases | Read-only foreground snapshot in secure existing workbench lifecycle; no send, storage, clipboard, inference or saved-history mutation |
| Persisted benchmark admission | Current canonical profiles and validated stream samples retain identical routing | Reject coercing numeric strings/fractional integer fields, duplicate/extra/missing keys and malformed cache values before metadata I/O | Connect actual stream parser, complete sample statistics, profile serialization and live-scoped routing in host fixtures; all performance/safety/freshness thresholds remain unchanged |
| Report evidence navigation | Explicit selection from the open report leads to the exact extracted text, file and range; retain parent page/search position | Reject invalid IDs, copied notes, foreign report objects, incomplete/blank evidence and stale owner/revision; pause/detach closes child review | Use current report objects, not generated labels as authority; at most the existing 80 units and 1,400-character excerpt bounds; no inference, storage or source mutation |
| Auto decision explanation | Twelve decision groups use the same CPU/GPU/null decision and reason as routing | Preserve all ten threshold boundary pairs and existing profile/routing fixtures | Five metadata-order/identity/freshness contracts; worker-only metadata I/O, no stale UI publication, no settings/engine/profile changes; explain inspection-time evidence, not actual running engine |
| Cloud failure recovery guidance | Seven cause/action groups lead from an actual request failure to explicit settings or full request review | Reject stale route/model/history/paused help; review the current edited prompt; unknown usage and budget checks cannot be bypassed | No automatic retry, provider error-body or credential disclosure; preserve the original 114 lifecycle assertions and connect classification to actual offline HTTP/parser failure fixtures |

The external picker may be foreground while another app is opened; MainActivity
cannot promise immediate detection of that transition. The recovery exception
is therefore explicitly limited to a single initiated picker round trip and its
five-minute memory lifetime. Actual write failure may leave a partial file;
recovery never silently overwrites that destination.

Voice checks report metadata/candidates, not proven playback. Counts in the
context preview are characters, not measured model tokens. Cloud cancellation
accounting remains an estimate, not provider billing evidence.

## Integration

Root is the sole writer. Preserve production ads/billing, engine binaries,
permission boundaries, limits and all final release gates. Register exact new
paths and fixtures. Require exact cumulative FAST/FULL, all six jobs and matching
current compatibility artifacts before the single official fast-forward; then
wait for its own revalidation. Automation stays paused. Actual Android/device,
live API and final independent release reviews remain last-stage work.

## Results

Root's host fixtures currently pass local context selection 55, cloud request
lifecycle 114 and persisted-profile/routing integration 124 assertions. The
profile fixture is RED against the original decoder at quoted schema admission
and GREEN with the strict decoder; existing benchmark profile/load policy 85
assertions still pass. These checks do not establish live API/device behavior.

Code recovery adds 91 assertions and preserves the prior 124; four deliberate
fault variants (missing TTL, extra pause, ordinary-pause recovery and restored
approval) are each detected. The field form adds 92 assertions across its fixed
6/12/8 case groups and preserves the existing 248 execution assertions. Independent
source review found no unresolved P0/P1 in the preview, form or recovery paths.

Voice readiness adds 159 assertions across the frozen 16 state, six language
choice and 12 cancellation groups. The four existing voice/offline/read/neural
policies retain 3,907 assertions, the queue regression passes, and all four
deliberately vulnerable variants are rejected. Source cross-review repaired a
Spinner focus-return edge by separating bound-screen invalidation from focused
action dispatch. The 15-second policy/poll deadline does not establish a bound
on third-party TTS Binder calls or shutdown latency.

The three final navigation/explanation/recovery scopes were approved and their
criteria recorded before those production edits. They are now integrated. Exact
evidence navigation adds 64 assertions and preserves the report, citation,
viewer-window and anchor fixtures (108 / 202,065 / 391 / 500 assertions in the
isolated owner's run). The child is owned by the report viewer, retains its
reading/search position and uses exact source substrings. Cross-review removed
an unnecessary `reward.blocked()` condition from read-only evidence access;
both report opening and evidence binding now share the original read guard.
The policy's pending/suspended reward state is distinct from the 30-minute
entitlement. No new execution entitlement is required merely to read a report.

Cloud failure guidance preserves the original 114 lifecycle assertions and adds
196 checks through the actual offline HTTP/parser, ledger/history and explicit
re-review path. Seven cause groups are covered, including stale context and
unknown/over-budget refusal; four deliberately faulty variants are detected.
It stores no separate replay payload and never automatically sends again.

Auto explanation adds 151 assertions: 12 decision groups, ten threshold boundary
pairs and five metadata-order/identity/freshness contracts. The existing profile
85, connected-routing 124 and stream-protocol 96 assertions still pass. The
strict decoder region remains byte-identical to root's approved hardening.
The explanation and selection share one decision implementation and do not
claim to identify the actual currently running engine.

Root's cumulative run compiled the registered sources together and passed 26
host fixtures, including all nine follow-up scopes and affected regressions.
This run used Java 21 `-source 17 -target 17`, not `--release 17`. All 26 changed
Java files parsed with source level 17. Source wiring guards, workflow YAML,
scope-audit regression tests, diff checks, and 1,632 string keys with matching
format signatures in each of five locales passed. These are source/host checks;
Android type compilation and exact cumulative FAST/FULL are still required.

Cumulative exact-SHA verification and final fixed-rubric reassessment are
pending. No new score is recorded in this pre-CI candidate document.

During the Auto explanation review, root found that the proposed listener and
the existing single-mode benchmark used a hard-coded `MainActivity` preference
file instead of the Activity's actual `getPreferences` store. The new explanation
was corrected before integration. A narrow pre-edit KPI addendum also authorizes
passing the current-mode value from `activity.getPreferences` in the existing
benchmark worker into its private run method: preserve CPU/GPU/cooperative choice
mapping, compare-all mode and every threshold; perform the read on the worker and
make zero preference writes. This fixes store identity without changing engine
selection thresholds or claiming measured performance.
