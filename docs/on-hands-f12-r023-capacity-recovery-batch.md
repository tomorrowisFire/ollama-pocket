# F12 r023 / AY — bounded full-directory recovery and cumulative integration

## Frozen scope and evidence

Parent r022 `1a467700747ca32e0da024ee913b16d02effec89`; integration base r018 `74af4159fc2bbf67e41334b76c17f27711f633e6`. The latest independent-development/batch-integration ordering permits one cumulative candidate containing r019 metadata, r020 reviewed restore reauthentication, r021 atomic creation capacity, r022 cross-module regression and this scoped repair. Historical r019–r022 SHAs are preserved; their individual CI acceptance is NOT_RUN. The exact repaired cumulative candidate must pass FAST/FULL before official promotion, followed by official-push revalidation. r018 official push FAST 46210773784 and FULL 46210773787 completed successfully with all six required jobs and matching unexpired APK, QA AAB and compatibility-audit archive receipts.

A/B/C simulated perspectives were frozen before the repair, without scores or claims of final independent review:

- A: reproduce the inaccessible orphan-cleanup path when an update at 1024 stable directory entries is interrupted after creating encrypted staging, leaving 1025 entries. Existing committed ciphertext must still authenticate and remain byte-identical.
- B: retain the 100-session and 1024-item normal limits and exact-revision replacement at capacity. Refuse another replacement staging allocation while already above 1024. Permit cleanup-only scanning of at most 1025 entries only when a bounded regular recognized staging file exists; reject 1026 and an overflow without an eligible staging file.
- C: require the existing separate inspect/review/discard operation, then verify return to 1024, restored catalog access and replacement saving. Preserve both committed sessions and all 1021 unrelated fixture files. No automatic cleanup, data format, entitlement, advertisement, model or native-route changes.

## Repair

`DeepSessionCheckpointStore.write` now checks replacement staging capacity under the same lock and after exact-revision authentication, before encryption or temporary allocation. Creation admission is unchanged. `DeepSessionOrphanCleanup.list` has a one-entry recovery allowance, contingent on an eligible staging candidate. The normal catalog remains bounded at 1024, and its UI-independent cleanup action restores access after an explicit reviewed deletion. Existing lock, no-follow, size, exact-digest and 100-result refusal rules remain in force. This is not general recovery for arbitrarily oversized directories.

## Actual local validation

The expanded integration fixture failed against the original r022 production sources at the 1025-entry cleanup lookup. After the repair it passed. A separate mutation restoring only the old store while keeping the repaired cleanup also failed at the expected refusal of another write, so both production changes have a detecting regression.

Exact checkout source was compiled with OpenJDK 21.0.13.1 using the compiler module and `-source 17 -target 17`: cipher 25, catalog 43, save recovery 29, store 163, orphan cleanup 29 and storage integration 86 assertions passed (375 total in six host fixtures). The integration fixture forcibly terminates real child JVMs at both ordinary and full-directory occupancy; the child simulates the staging phase, not a production-writer crash hook. It also covers over-limit refusal, no-stage/oversized/symlink overflow rejection, explicit cleanup and ciphertext/unrelated-file preservation. Assertions are not separate independent scenarios.

The current local runtime lacks `ct.sym`; these local results do not establish `--release 17` API compatibility. Exact CI retains the existing `javac --release 17` commands. Scope-rule unit tests, brand/UI wiring, sidebar, advertisement production lock, Hangul audit and five-locale resource parity passed locally. Tested repair blobs: store `2ba7f7a499206e183df13cabf96f46220f537cec`, cleanup `3200132ef4641e3b5484c052bc36867eb13dfe94`, integration fixture `51e6244632befbf6aab1a7faf86551ebb999900c`.

Exact candidate CI is pending at preparation. Synthetic opaque host payloads are not complete report/dialogue or Android lifecycle tests. Actual Android process death, Keystore/provider behavior, power-loss durability, device performance and final independent product review remain NOT_RUN. Original release requirements and the paused automation remain unchanged.
