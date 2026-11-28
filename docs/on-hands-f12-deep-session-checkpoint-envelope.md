# F12 r015 / AJ — private deep-session checkpoint envelope (detached module)

Parent r014a: 73ca4007190db217bb1e8995238983e894ed7ad0. r013a FAST 46193394305 and FULL 46193394332 are in progress; no branch update or promotion in this module.

A/B/C simulated scope: A — explicit reviewed persistence/restore only; no change to user-visible workflow yet. B — bound checkpoint payload to 2 MiB, AES-GCM with provider-generated 96-bit IV, authenticate format version and random workspace ID, reject malformed, over-limit and wrong-scope data. C — wrong-key, tampering, malformed length, version, nonce, wrong workspace and boundary tests; fail closed. No plaintext disk write, key generation, Android integration, export, reward grant, automatic inference or backup change in this module. The payload cap is not a file attachment limit.

Local isolated test: OpenJDK 21, javac --release 17, DeepSessionCheckpointCipherTest: PASS 25 checks. Source blob 553d2627cf4c297b6fed37c808d59a2069b1e289; test blob 8f88d515b9d4fa4c01b2ec3898be61295c5298bd. GitHub FAST/FULL NOT_RUN for this detached source-only module. Android Keystore/provider behavior NOT_RUN.

Remaining independent work: exact bounded plan/report/dialogue/checkpoint codec; app-private no-backup atomic store with Keystore key; explicit save/restore/delete UI, locale and lifecycle integration; preserve original report/digest and private progress, no automatic execution or persisted reward entitlement; handle corrupt data, storage failure and no silent loss. Add test to FAST and scope allowlist plus native checkpoint marker at coordinated integration. Device and independent reviewer tests remain NOT_RUN. No release.
