#!/usr/bin/env python3
"""Verify the exact F11-3..7 tracked-tree delta, not runtime data or release approval."""
import json
import re
import subprocess
from pathlib import Path

BASELINE = "fe5be0a8037fa37d5c1cce77752c60946ec9216d"
STAGE = "F11-7-integration-candidate"
CHECKPOINT = "docs/on-hands-native-checkpoint.json"
MODIFIABLE = frozenset([
  ".github/workflows/java-compile.yml",
  ".github/workflows/build-coop-apk.yml",
  "app/src/main/java/com/ollamapocket/app/AutomationUi.java",
  "app/src/main/java/com/ollamapocket/app/BranchWorkflowRun.java",
  "app/src/main/java/com/ollamapocket/app/CloudApi.java",
  "app/src/main/java/com/ollamapocket/app/HuggingFaceCatalog.java",
  "app/src/main/java/com/ollamapocket/app/LocalInferenceStream.java",
  "app/src/main/java/com/ollamapocket/app/ModelSearchCache.java",
  "app/src/main/java/com/ollamapocket/app/ModelSearchWorkers.java",
  "app/src/main/java/com/ollamapocket/app/ModelVariantCatalog.java",
  "app/src/main/java/com/ollamapocket/app/OnHandsVoice.java",
  "app/src/main/java/com/ollamapocket/app/ReviewedLocalPolicy.java",
  "app/src/main/java/com/ollamapocket/app/ToolJsonPolicy.java",
  "app/src/main/java/com/ollamapocket/app/VoiceInteractionPolicy.java",
  "app/src/main/java/com/ollamapocket/app/VoiceQueuePolicy.java",
  "app/src/main/java/com/ollamapocket/app/WhisperCapture.java",
  "app/src/main/java/com/ollamapocket/app/WhisperCapturePolicy.java",
  "app/src/main/java/com/ollamapocket/app/WorkflowBranchPlan.java",
  "app/src/main/res/values/strings.xml",
  "app/src/main/res/values-ko/strings.xml",
  "app/src/main/res/values-b+zh+Hans/strings.xml",
  "app/src/main/res/values-b+zh+Hant/strings.xml",
  "app/src/main/res/values-ja/strings.xml",
  "docs/on-hands-native-checkpoint.json",
  "scripts/test_sidebar_contract.py",
  "scripts/collect_ci_evidence.py",
  "tests/test_collect_ci_evidence.py",
  "tests/CloudStreamTest.java",
  "tests/LocalInferenceStreamTest.java",
  "tests/ModelSearchBatchTest.java",
  "tests/ModelSearchWorkersTest.java",
  "tests/ReviewedExecutionIntegrationTest.java",
  "tests/VoiceInteractionPolicyTest.java",
  "tests/VoiceQueuePolicyTest.java",
  "tests/WhisperCapturePolicyTest.java",
  "tests/WorkflowBranchPlanTest.java"
])
ADDITIONS = frozenset([
  "scripts/test_f11_scope.py",
  "tests/test_f11_scope.py",
  "tests/F11IntegratedPolicyTest.java",
  "docs/on-hands-f11-7-integration.md",
  "docs/on-hands-f11-3-6-integration-r001.md",
  "docs/on-hands-f11-3-6-integration-r002.md",
  "docs/on-hands-f11-3-6-integration-r003.md",
  "docs/on-hands-f11-3-6-integration-r004.md",
  "docs/on-hands-f11-3-6-integration-r005.md",
  "docs/on-hands-f11-3-6-integration-r006.md",
  "docs/on-hands-f11-3-increment-1.md",
  "docs/on-hands-f11-3-increment-2.md",
  "docs/on-hands-f11-3-increment-3.md",
  "docs/on-hands-f11-3-increment-4.md",
  "docs/on-hands-f11-3-increment-5.md",
  "docs/on-hands-f11-3-increment-6.md",
  "docs/on-hands-f11-4-increment-1.md",
  "docs/on-hands-f11-4-increment-2.md",
  "docs/on-hands-f11-4-increment-4.md",
  "docs/on-hands-f11-4-increment-5.md",
  "docs/on-hands-f11-4-increment-6.md",
  "docs/on-hands-f11-5-increment-1.md",
  "docs/on-hands-f11-5-increment-2.md",
  "docs/on-hands-f11-5-increment-3.md",
  "docs/on-hands-f11-5-increment-4.md",
  "docs/on-hands-f11-5-increment-5.md",
  "docs/on-hands-f11-5-increment-6.md",
  "docs/on-hands-f11-6-increment-1.md",
  "docs/on-hands-f11-6-increment-2.md",
  "docs/on-hands-f11-6-increment-3.md",
  "docs/on-hands-f11-6-increment-4.md",
  "docs/on-hands-f11-6-increment-5.md",
  "docs/on-hands-f11-6-increment-6.md",
  "docs/on-hands-f11-4-r003-regression.md"
])
F12_STAGE = "F12-file-intake-integration-candidate"
F12_BASELINE = "0152869a25bfa63e1e6e94c5ebb079ccc0facba8"
F12_MODIFIABLE = frozenset([
  "app/src/main/java/com/ollamapocket/app/ProjectReportHandoff.java",
  "tests/ProjectReportHandoffTest.java",
  ".github/workflows/java-compile.yml",
  "scripts/test_onhand_brand_contract.py",
  "app/src/main/java/com/ollamapocket/app/AdSupport.java",
  "app/src/main/java/com/ollamapocket/app/AutomationUi.java",
  "app/src/main/java/com/ollamapocket/app/ArtifactFileExport.java",
  "tests/ArtifactFileExportTest.java",
  "app/src/main/java/com/ollamapocket/app/DocumentBatchPolicy.java",
  "app/src/main/java/com/ollamapocket/app/DocumentBatchSchedule.java",
  "app/src/main/java/com/ollamapocket/app/DocumentCitationCoverage.java",
  "app/src/main/java/com/ollamapocket/app/DocumentBatchUi.java",
  "app/src/main/java/com/ollamapocket/app/DocumentBatchRunner.java",
  "app/src/main/java/com/ollamapocket/app/DocumentBatchReport.java",
  "tests/DocumentBatchPolicyTest.java",
  "tests/DocumentBatchScheduleTest.java",
  "tests/DocumentCitationCoverageTest.java",
  "tests/DocumentBatchReportTest.java",
  "app/src/main/java/com/ollamapocket/app/KnowledgeLibrary.java",
  "tests/KnowledgeImportPolicyTest.java",
  "app/src/main/java/com/ollamapocket/app/AttachmentText.java",
  "app/src/main/java/com/ollamapocket/app/DocumentWindow.java",
  "app/src/main/java/com/ollamapocket/app/ImageOcr.java",
  "app/src/main/java/com/ollamapocket/app/MainActivity.java",
  "app/src/main/java/com/ollamapocket/app/OcrPolicy.java",
  "app/src/main/java/com/ollamapocket/app/OfficeText.java",
  "app/src/main/java/com/ollamapocket/app/PdfExcerpt.java",
  "app/src/main/java/com/ollamapocket/app/PdfTextClient.java",
  "app/src/main/java/com/ollamapocket/app/VisionImagePolicy.java",
  "app/src/main/res/values/strings.xml",
  "app/src/main/res/values-ko/strings.xml",
  "app/src/main/res/values-b+zh+Hans/strings.xml",
  "app/src/main/res/values-b+zh+Hant/strings.xml",
  "app/src/main/res/values-ja/strings.xml",
  "tests/AttachmentTextTest.java",
  "tests/DocumentWindowTest.java",
  "tests/OcrPolicyTest.java",
  "tests/OfficeTextTest.java",
  "tests/PdfExcerptTest.java",
  "tests/VisionImagePolicyTest.java",
  "docs/on-hands-native-checkpoint.json",
  "scripts/test_f11_scope.py",
  "tests/test_f11_scope.py"
])
F12_ADDITIONS = frozenset([
  "app/src/main/java/com/ollamapocket/app/DeepSessionCheckpointCipher.java",
  "app/src/main/java/com/ollamapocket/app/DeepSessionCheckpointStore.java",
  "app/src/main/java/com/ollamapocket/app/DeepSessionPlanBridge.java",
  "app/src/main/java/com/ollamapocket/app/DeepSessionPlanCodec.java",
  "app/src/main/java/com/ollamapocket/app/DeepSessionAndroidStorage.java",
  "app/src/main/java/com/ollamapocket/app/DeepSessionPayload.java",
  "docs/on-hands-f12-deep-session-atomic-store.md",
  "docs/on-hands-f12-deep-session-checkpoint-envelope.md",
  "docs/on-hands-f12-deep-session-plan-bridge.md",
  "docs/on-hands-f12-deep-session-plan-codec.md",
  "docs/on-hands-f12-deep-session-android-storage.md",
  "docs/on-hands-f12-deep-session-payload.md",
  "tests/DeepSessionCheckpointCipherTest.java",
  "tests/DeepSessionCheckpointStoreTest.java",
  "tests/DeepSessionPlanBridgeTest.java",
  "tests/DeepSessionPlanCodecTest.java",
  "tests/DeepSessionPayloadTest.java",
  "app/src/main/java/com/ollamapocket/app/DeepSessionCheckpointCatalog.java",
  "tests/DeepSessionCheckpointCatalogTest.java",
  "docs/on-hands-f12-deep-session-catalog.md",
  "docs/on-hands-f12-deep-session-save-ui.md",
  "docs/on-hands-f12-deep-session-restore-ui.md",
  "docs/on-hands-f12-r016-ui-integration.md",
  "app/src/main/java/com/ollamapocket/app/DeepSessionOrphanCleanup.java",
  "tests/DeepSessionOrphanCleanupTest.java",
  "docs/on-hands-f12-deep-session-orphan-cleanup.md",
  "docs/on-hands-f12-r017-cleanup-integration.md",
  "app/src/main/java/com/ollamapocket/app/DeepSessionSaveRecovery.java",
  "tests/DeepSessionSaveRecoveryTest.java",
  "docs/on-hands-f12-deep-session-save-recovery.md",
  "docs/on-hands-f12-r018-save-recovery-integration.md",
  "docs/on-hands-f12-deep-session-catalog-metadata.md",
  "docs/on-hands-f12-r019-catalog-integration.md",
  "docs/on-hands-f12-r020-restore-recheck.md",
  "docs/on-hands-f12-r021-atomic-session-capacity.md",
  "tests/DeepSessionStorageIntegrationTest.java",
  "docs/on-hands-f12-r022-storage-integration-regression.md",
  "docs/on-hands-f12-r023-capacity-recovery-batch.md",
  "docs/on-hands-f12-r015-core-integration.md",
  "docs/on-hands-f12-r014-integration.md",
  "docs/on-hands-f12-r014b-test-repair.md",
  "docs/on-hands-f12-r013-integration.md",
  "docs/on-hands-f12-r012-integration.md",
  "docs/on-hands-f12-input-budget-hardening.md",
  "docs/on-hands-f12-compact-project-report.md",
  "docs/on-hands-f12-r008-integration.md",
  "docs/on-hands-f12-r009-integration.md",
  "docs/on-hands-f12-r010-integration.md",
  "docs/on-hands-f12-r011-integration.md",
  "app/src/main/java/com/ollamapocket/app/DeepDialogueExport.java",
  "tests/DeepDialogueExportTest.java",
  "docs/on-hands-f12-dialogue-export.md",
  "app/src/main/java/com/ollamapocket/app/DeepFollowUpPolicy.java",
  "tests/DeepFollowUpPolicyTest.java",
  "docs/on-hands-f12-follow-up-policy.md",
  "docs/on-hands-f12-follow-up-runner.md",
  "docs/on-hands-f12-follow-up-ui.md",
  "docs/on-hands-f12-reward-recovery.md",
  "docs/on-hands-f12-follow-up-locales.md",
  "docs/on-hands-f12-follow-up-integration.md",
  "app/src/main/java/com/ollamapocket/app/DeepChatPolicy.java",
  "tests/DeepChatPolicyTest.java",
  "docs/on-hands-f12-source-zip.md",
  "docs/on-hands-f12-large-report-export.md",
  "docs/on-hands-f12-deep-chat-policy.md",
  "docs/on-hands-f12-deep-chat-reward.md",
  "docs/on-hands-f12-deep-chat-ui.md",
  "docs/on-hands-f12-deep-chat-locales.md",
  "docs/on-hands-f12-deep-chat-integration.md",
  "docs/on-hands-f12-batch-expansion-policy.md",
  "docs/on-hands-f12-batch-expansion-integration.md",
  "docs/on-hands-f12-file-import-text.md",
  "docs/on-hands-f12-file-import-office.md",
  "docs/on-hands-f12-file-import-media.md",
  "docs/on-hands-f12-file-import-ui.md",
  "docs/on-hands-f12-file-import-integration.md"
])
# r039 is one exact development delta, not a general model-catalog exemption.
R039_REVISION = "F12-r039-q1-integrated-catalog"
R039_BASELINE = "96e5797a75e5f516495a2dd5bc874ab073a9c8e6"
R039_BLOBS = {
    "app/src/main/java/com/ollamapocket/app/MainActivity.java": "9e315b77604683f5eb0920d809b4bce1b4dc00b2",
    "app/src/main/java/com/ollamapocket/app/ModelListFilter.java": "c24f31bfc49aa08c7a822e43889252dd95a2e6a4",
    "app/src/main/java/com/ollamapocket/app/ModelVariantCatalog.java": "2ba607afae0049e96311c5c55914686c732e923a",
    "tests/ModelListFilterTest.java": "458f5d1b58802d8c6a82f509c16193a54422715f",
    "tests/ModelVariantCatalogTest.java": "a9fe44f8cf56dea9250e2c0bea2614d632a35c3a",
}
R039_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
# r040 is a narrowly reviewed successor, not a change to the r039 rules.
R040_REVISION = "F12-r040-ollama-runtime-closure"
R040_BASELINE = "44115becdd18317de005982b469fa742f24ab891"
R040_BLOBS = {
    ".github/workflows/build-coop-apk.yml": "f85f91bb19e4efd73dd5c29538135cb7e97a4dff",
    "scripts/release_audit.py": "ccbd72602c6922c96a3ebf33bbe129d4eb4db7c0",
}
R040_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R041_REVISION = "F12-r041-ollama-adjacent-runtime"
R041_BASELINE = "2e6a5a3b6799637f79cba1e9a060f6cadfda2cef"
R041_BLOBS = {
    ".github/workflows/build-coop-apk.yml": "9fd00bfd898ba77a20fe0c44dd68e2d796a1e9ff",
    "scripts/release_audit.py": "922f46a470a72ec896233148edc0a54b84e2ad0d",
}
R041_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R042_REVISION = "F12-r042-readonly-preview-no-model"
R042_BASELINE = "939595a299d9a4d7f64275ae31372d5deaa61e86"
R042_BLOBS = {
    "app/src/main/java/com/ollamapocket/app/MainActivity.java": "0742dcb481f7440fac816449b7be5826449b3a85",
    "scripts/test_sidebar_contract.py": "2c675385811777bb36764da90707f6903d1dda96",
}
R042_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R043_REVISION = "F12-r043-attachment-stale-model-boundary"
R043_BASELINE = "0273c98755147dcd0cb983cc0970ec1ad8219901"
R043_BLOBS = {
    "app/src/main/java/com/ollamapocket/app/MainActivity.java": "03c2572a80f15537b877a4efe9b549ec9aa7840d",
    "scripts/test_sidebar_contract.py": "b5309ef8d037ceebb6c07400f191456f6f2ce44a",
}
R043_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R044_REVISION = "F12-r044-retain-transient-model-free-draft"
R044_BASELINE = "b47dbc4c21d74e843e8e35d48963e45212cd1d6d"
R044_BLOBS = {
    "app/src/main/java/com/ollamapocket/app/MainActivity.java": "3ec1fdeabd392bfb7fda7d63109d5721ad875b5c",
    "scripts/test_sidebar_contract.py": "b238fe25d726e465c119d88523312b71825ecd9d",
}
R044_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R045_REVISION = "F12-r045-readable-normal-attachment-size-status"
R045_BASELINE = "833b2c4ffeaabc6087c95c820450923891a1d0c5"
R045_BLOBS = {
    "app/src/main/java/com/ollamapocket/app/MainActivity.java": "d2e6c32c4ee152e9c2754416e52cdffbe25d7c33",
}
R045_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R046_REVISION = "F12-r046-readable-workflow-editor-validation"
R046_BASELINE = "cb53ce974f1bc6f75d94114e3f81164a8e322b37"
R046_BLOBS = {
    "app/src/main/java/com/ollamapocket/app/AutomationUi.java": "7503952c4ce22eb1d282029dd5cfa3284b32c6bd",
}
R046_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R047_REVISION = "F12-r047-workflow-notice-in-action-viewport"
R047_BASELINE = "eba7fc037cd8f7627565748ac71f10f5e468ff30"
R047_BLOBS = {"app/src/main/java/com/ollamapocket/app/AutomationUi.java": "1dac9287c5a6c1e592f3b9408f2f18131b00bd76"}
R047_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R048_REVISION = "F12-r048-project-version-picker-recovery"
R048_BASELINE = "fda671b7d67b00eef501c7b9c5341a943d3b789d"
R048_BLOBS = {'app/src/main/java/com/ollamapocket/app/MainActivity.java': '1190f0edfa0b5a5c0b1a628573ebc0266a43c75d', 'app/src/main/java/com/ollamapocket/app/ProjectWorkspaceUi.java': '88f46050557a75b4fd54c93185c54bd7a4e22932', 'app/src/main/java/com/ollamapocket/app/ArtifactFileExport.java': 'd52b2136fb94f84933da39b394f482debbbc0dc3', 'app/src/main/java/com/ollamapocket/app/PendingProjectExport.java': 'fcedbbf9209659fec127b9d259d11466e59cff81'}
R048_ADDITIONS = frozenset(("app/src/main/java/com/ollamapocket/app/PendingProjectExport.java",))
R048_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R049_REVISION = 'F12-r049-truncation-aware-workflow-retry'
R049_BASELINE = 'c4ea7690bef6f3183e9cfc5d05c2d2f8f4c16c46'
R049_BLOBS = {'.github/workflows/build-coop-apk.yml': '08392cde96232f06cc7ea7509992641303630e6d', 'app/src/main/java/com/ollamapocket/app/LocalWorkflow.java': '6ffb99d6429d62d1a3f97fca0e2723075fe8f5df', 'app/src/main/java/com/ollamapocket/app/WorkflowPolicy.java': 'f9733d8c8a40c7661b9f50d7b8f7149aeadcfb91', 'tests/WorkflowPolicyTest.java': 'c709b11a95c002bbfc688bf44743b428f628ca9f'}
R049_CONTROL_FILES = frozenset((CHECKPOINT, "scripts/test_f11_scope.py"))
R050_REVISION = "F12-r050-offline-workflow-transport-witness"
R050_BASELINE = "69403575606e11ebdfe6d7b34e8c64905bee27f4"
R050_BLOBS = {'app/src/main/java/com/ollamapocket/app/LocalWorkflow.java': 'f0b3a5092bf16bf2b5e1612f943ef57691db63e0', 'app/src/main/java/com/ollamapocket/app/OllamaHttp.java': '85f0f3a34542572abdca2587b7e88b0ef8c469e1', 'app/src/main/java/com/ollamapocket/app/WorkflowTransportProbe.java': '529e42c2c75474f6cfd3f62b78276019cb9c8f97', 'app/src/main/java/com/ollamapocket/app/WorkflowTransportQa.java': 'e975d2fe8db216e5d7f41f1625b08eafdaed1742'}
R050_ADDITIONS = frozenset(('app/src/main/java/com/ollamapocket/app/WorkflowTransportProbe.java', 'app/src/main/java/com/ollamapocket/app/WorkflowTransportQa.java'))
R050_CONTROL_FILES = R049_CONTROL_FILES
R051_REVISION = 'F12-r051-offline-workflow-4xx-witness'
R051_BASELINE = '085a00e8f060acf11d2c4309b58bddf08df797d8'
R051_BLOBS = {'app/src/main/java/com/ollamapocket/app/OllamaHttp.java': 'aac3992c4c0c456a71da82597a2d5398f9cb6858', 'app/src/main/java/com/ollamapocket/app/WorkflowTransportProbe.java': 'a253efd52cf13a29b2ad8bf039cebc0e713f155b'}
R051_CONTROL_FILES = R049_CONTROL_FILES
R052_REVISION = 'F12-r052-no-silent-workflow-truncation'
R052_BASELINE = '8379eee6723badb79f6d583d6fba4e18a31ec63e'
R052_BLOBS = {'app/src/main/java/com/ollamapocket/app/LocalWorkflow.java': '0daef75576b4baa7408deab1ed8676ed45dd9b75'}
R052_CONTROL_FILES = R049_CONTROL_FILES

R053_REVISION = 'F12-r053-no-silent-document-truncation'
R053_BASELINE = '79f920069ecd5f5ab37a13c35130d8fce06eda1d'
R053_BLOBS = {'app/src/main/java/com/ollamapocket/app/DocumentBatchRunner.java': '7501b19e1ac8daa6353ade24a6d8807279a2d7a5'}
R053_CONTROL_FILES = R049_CONTROL_FILES

R054_REVISION = 'F12-r054-reviewed-input-capacity-ux'
R054_BASELINE = 'f38a4b86514c490ef4fa72597fa7b351ec95687d'
R054_MODIFY = {'app/src/main/java/com/ollamapocket/app/OllamaHttp.java': '8a3095f74ba6698d4363a7bbebb552282050640d', 'app/src/main/java/com/ollamapocket/app/DocumentBatchRunner.java': 'a02cdf69573314f0a17c8337200ecb7e0518ec98', 'app/src/main/java/com/ollamapocket/app/DocumentBatchUi.java': '9d596ac465d9a025f6157bef1fef9facfd550a9a', 'app/src/main/java/com/ollamapocket/app/KnowledgeWorkspaceUi.java': 'ffbe64ec90175bbe4c851fb90d381ac63abe334f'}
R054_ADD = {'app/src/main/java/com/ollamapocket/app/ReviewedInputCapacity.java': 'd0c804371d0c98f04095338dcd1de1d926fd75c4', 'tests/ReviewedInputCapacityTest.java': '2be3e07ed5ec19601990e3347960832eac1eb961', 'app/src/main/res/values/reviewed_input_capacity.xml': 'b4a4f74a7a118015aa1737037a44cd23d7b94e9f', 'app/src/main/res/values-b+zh+Hans/reviewed_input_capacity.xml': 'c45decc0b3116d1a1eb448d9be0e87b6dd012c80', 'app/src/main/res/values-b+zh+Hant/reviewed_input_capacity.xml': 'b9d0e842bdef9e90a1739bc872a4e6fd7a4b8c87', 'app/src/main/res/values-ja/reviewed_input_capacity.xml': '750b81e40879f2050e703cdddf9f53ff882ee0cd', 'app/src/main/res/values-ko/reviewed_input_capacity.xml': '99e10dac82d1129e3572e70c73232d01c5ba7284'}
R054_CONTROLS = R049_CONTROL_FILES

R054A_REVISION = 'F12-r054a-canonical-reviewed-input-translations'
R054A_BASELINE = 'ae6b497ecc0bae50f40598086d63f7066fcef68a'
R054A_LOCALES = {'app/src/main/res/values-b+zh+Hans/strings.xml': ['fc9856724ccfae53cadb3d1f03d89c0f411efa4b', 'a6d56309ba22bc42d4a25aa20b9b77a905bda97f'], 'app/src/main/res/values-b+zh+Hant/strings.xml': ['ff3425cb2a7647e1debe6dad6e6cd31cc9359ac8', 'be1002f7831203d9a2f15362b2ed2fecda421a46'], 'app/src/main/res/values-ja/strings.xml': ['b300371e1158601252085c817b16fdedd40d73de', 'e38be5897ee125f19081a284a47548cd629d1019'], 'app/src/main/res/values-ko/strings.xml': ['3ae48be6f89b17ba0deb3a917e39fe5f40097762', '9ab67ec2fb01649452891b1d2a1cead3e2cc1626'], 'app/src/main/res/values/strings.xml': ['da4c8f597152d1672ab3d27dbab64754ba7af6ac', 'a29d53f545e7e9e1c191480bf0e901e0ac265574']}
R054A_REMOVE = {'app/src/main/res/values-b+zh+Hans/reviewed_input_capacity.xml': 'c45decc0b3116d1a1eb448d9be0e87b6dd012c80', 'app/src/main/res/values-b+zh+Hant/reviewed_input_capacity.xml': 'b9d0e842bdef9e90a1739bc872a4e6fd7a4b8c87', 'app/src/main/res/values-ja/reviewed_input_capacity.xml': '750b81e40879f2050e703cdddf9f53ff882ee0cd', 'app/src/main/res/values-ko/reviewed_input_capacity.xml': '99e10dac82d1129e3572e70c73232d01c5ba7284', 'app/src/main/res/values/reviewed_input_capacity.xml': 'b4a4f74a7a118015aa1737037a44cd23d7b94e9f'}
R054A_CONTROLS = R049_CONTROL_FILES
R055_REVISION = "F12-r055-retained-batch-context-guidance"
R055_BASELINE = "f4dfbcc95e1fd2f4fb9aaccb10517449f47bf6b3"
R055_MODIFY = {'app/src/main/java/com/ollamapocket/app/DocumentBatchUi.java': ('9d596ac465d9a025f6157bef1fef9facfd550a9a', '3a0ef2e539bcd370eebe38977ed176fe1088fe50'), '.github/workflows/java-compile.yml': ('9bc1bb5686b757ef73309a131abef6ab170091e2', '7047c07736ff11ec1f246edcb7c0429b12998927')}
R055_ADD = {'tests/test_r055_retained_report.py': 'a16d59440b1e5352d18e6e16cc5556719652a415', 'tests/BatchRetainedUiHarness.java.in': '88bb0bffcb3fbfa7c91bbd2ca17afd9aa65c629c'}
R055_CONTROLS = {"docs/on-hands-native-checkpoint.json":"e8e4d12573cd82239e7714dcf396c9b1e20cd396",
                 "scripts/test_f11_scope.py":"8453bc3de5553bfc3c541eb5c37505f24d1e3de0"}
SHA = re.compile(r"[0-9a-f]{40}")

def git(*args):
    result = subprocess.run(["git", *args], capture_output=True, check=True, timeout=60)
    if len(result.stdout) > 8_000_000:
        raise ValueError("Git tree limit")
    return result.stdout

def read_tree(commit):
    if not SHA.fullmatch(commit or ""):
        raise ValueError("Exact commit required")
    entries = {}
    for record in git("ls-tree", "-r", "-z", commit).split(b"\0"):
        if not record:
            continue
        raw, path = record.split(b"\t", 1)
        mode, kind, digest = raw.decode("ascii").split(" ")
        name = path.decode("utf-8", "strict")
        if name in entries or not SHA.fullmatch(digest):
            raise ValueError("Invalid Git tree")
        entries[name] = (mode, kind, digest)
    if not entries:
        raise ValueError("Empty Git tree")
    return entries

def audit(before, after, modifiable=MODIFIABLE, additions=ADDITIONS):
    failures = []
    for path in sorted(set(before) | set(after)):
        old, new = before.get(path), after.get(path)
        if old == new:
            continue
        if old is None:
            if path not in additions or new[:2] != ("100644", "blob"):
                failures.append("Unexpected addition: " + path)
        elif new is None:
            failures.append("Unexpected deletion: " + path)
        elif path not in modifiable or old[:2] != new[:2] or new[1] != "blob":
            failures.append("Unexpected modification or mode: " + path)
    return failures

def audit_r039(prior, after):
    allowed = frozenset(R039_BLOBS) | R039_CONTROL_FILES
    failures = audit(prior, after, allowed, frozenset())
    for path, digest in R039_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r039 product blob is missing, unexpected or wrong mode: " + path)
    return failures

def audit_r040(prior, after):
    allowed = frozenset(R040_BLOBS) | R040_CONTROL_FILES
    failures = audit(prior, after, allowed, frozenset())
    for path, digest in R040_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r040 packaging blob is missing, unexpected or wrong mode: " + path)
    for path in R040_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r040 controlled checkpoint file missing, unchanged or wrong mode: " + path)
    return failures

def audit_r041(prior, after):
    failures = audit(prior, after, frozenset(R041_BLOBS) | R041_CONTROL_FILES, frozenset())
    for path, digest in R041_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r041 native-loader scope blob mismatch: " + path)
    for path in R041_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r041 control missing, unchanged or wrong mode: " + path)
    return failures


def audit_r042(prior, after):
    failures = audit(prior, after, frozenset(R042_BLOBS) | R042_CONTROL_FILES, frozenset())
    for path, digest in R042_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r042 local-preview scope blob mismatch: " + path)
    for path in R042_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r042 control missing, unchanged or wrong mode: " + path)
    return failures


def audit_r043(prior, after):
    failures = audit(prior, after, frozenset(R043_BLOBS) | R043_CONTROL_FILES, frozenset())
    for path, digest in R043_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r043 attachment-model scope blob mismatch: " + path)
    for path in R043_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r043 control missing, unchanged or wrong mode: " + path)
    return failures


def audit_r044(prior, after):
    failures = audit(prior, after, frozenset(R044_BLOBS) | R044_CONTROL_FILES, frozenset())
    for path, digest in R044_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r044 transient draft scope blob mismatch: " + path)
    for path in R044_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r044 control missing, unchanged or wrong mode: " + path)
    return failures


def audit_r045(prior, after):
    failures = audit(prior, after, frozenset(R045_BLOBS) | R045_CONTROL_FILES, frozenset())
    for path, digest in R045_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r045 normal attachment status scope blob mismatch: " + path)
    for path in R045_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r045 control missing, unchanged or wrong mode: " + path)
    return failures

def audit_r046(prior, after):
    failures = audit(prior, after, frozenset(R046_BLOBS) | R046_CONTROL_FILES, frozenset())
    for path, digest in R046_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r046 workflow editor notice scope blob mismatch: " + path)
    for path in R046_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r046 control missing, unchanged or wrong mode: " + path)
    return failures

def audit_r047(prior, after):
    failures = audit(prior, after, frozenset(R047_BLOBS) | R047_CONTROL_FILES, frozenset())
    for path, digest in R047_BLOBS.items():
        if prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r047 workflow notice viewport scope blob mismatch: " + path)
    for path in R047_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r047 control missing, unchanged or wrong mode: " + path)
    return failures

def audit_r048(prior, after):
    failures = audit(prior, after, (frozenset(R048_BLOBS) - R048_ADDITIONS) | R048_CONTROL_FILES,
                     R048_ADDITIONS)
    for path, digest in R048_BLOBS.items():
        if (path in prior) == (path in R048_ADDITIONS) or prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r048 project picker recovery scope blob mismatch: " + path)
    for path in R048_CONTROL_FILES:
        if prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r048 control missing, unchanged or wrong mode: " + path)
    return failures

def audit_r049(prior, after):
    failures = audit(prior, after, frozenset(R049_BLOBS) | R049_CONTROL_FILES, frozenset())
    for path, digest in R049_BLOBS.items():
        if path not in prior or prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r049 exact workflow/QA blob mismatch: " + path)
    for path in R049_CONTROL_FILES:
        if path not in prior or prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r049 control missing, unchanged or wrong mode: " + path)
    return failures

def audit_r050(prior, after):
    failures = audit(prior, after, (frozenset(R050_BLOBS) - R050_ADDITIONS) | R050_CONTROL_FILES, R050_ADDITIONS)
    for path, digest in R050_BLOBS.items():
        if (path in prior) == (path in R050_ADDITIONS) or prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r050 exact diagnostics-only blob mismatch: " + path)
    for path in R050_CONTROL_FILES:
        if path not in prior or prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r050 controlled checkpoint missing, unchanged or wrong mode: " + path)
    return failures

def audit_r051(prior, after):
    failures = audit(prior, after, frozenset(R051_BLOBS) | R051_CONTROL_FILES, frozenset())
    for path, digest in R051_BLOBS.items():
        if path not in prior or prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r051 exact two 4xx diagnostic blobs mismatch: " + path)
    for path in R051_CONTROL_FILES:
        if path not in prior or prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r051 controlled checkpoint missing, unchanged or wrong mode: " + path)
    return failures

def audit_r052(prior, after):
    failures = audit(prior, after, frozenset(R052_BLOBS) | R052_CONTROL_FILES, frozenset())
    for path, digest in R052_BLOBS.items():
        if path not in prior or prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r052 exact workflow-only no-truncation blob mismatch: " + path)
    for path in R052_CONTROL_FILES:
        if path not in prior or prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r052 controlled checkpoint missing, unchanged or wrong mode: " + path)
    return failures

def audit_r053(prior, after):
    failures = audit(prior, after, frozenset(R053_BLOBS) | R053_CONTROL_FILES, frozenset())
    for path, digest in R053_BLOBS.items():
        if path not in prior or prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", digest):
            failures.append("r053 exact document-runner-only no-truncation blob mismatch: " + path)
    for path in R053_CONTROL_FILES:
        if path not in prior or prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            failures.append("r053 controlled checkpoint missing, unchanged or wrong mode: " + path)
    return failures

def audit_r054(prior, after):
    bad = audit(prior, after, frozenset(R054_MODIFY) | R054_CONTROLS, frozenset(R054_ADD))
    for path, sha in R054_MODIFY.items():
        if path not in prior or prior.get(path) == after.get(path) or after.get(path) != ("100644", "blob", sha):
            bad.append("r054 modified path differs from exact reviewed input scope: " + path)
    for path, sha in R054_ADD.items():
        if path in prior or after.get(path) != ("100644", "blob", sha):
            bad.append("r054 new path differs from exact reviewed input scope: " + path)
    for path in R054_CONTROLS:
        if path not in prior or prior.get(path) == after.get(path) or after.get(path, ())[:2] != ("100644", "blob"):
            bad.append("r054 control missing, unchanged or wrong mode: " + path)
    return bad


def audit_r054a(prior, after):
    # Only the exact five newly-added R054 resource files may be consolidated.
    bad=[]
    for path, old_sha in R054A_REMOVE.items():
        if prior.get(path) != ("100644", "blob", old_sha) or path in after:
            bad.append("r054a moved resource is not the exact prior new file: " + path)
    p={k:v for k,v in prior.items() if k not in R054A_REMOVE}
    q={k:v for k,v in after.items() if k not in R054A_REMOVE}
    bad.extend(audit(p,q,frozenset(R054A_LOCALES)|R054A_CONTROLS,frozenset()))
    for path,(old_sha,new_sha) in R054A_LOCALES.items():
        if prior.get(path)!=("100644","blob",old_sha) or after.get(path)!=("100644","blob",new_sha):
            bad.append("r054a locale must be the exact relocated unchanged string: " + path)
    for path in R054A_CONTROLS:
        if path not in prior or prior.get(path)==after.get(path) or after.get(path,())[:2]!=("100644","blob"):
            bad.append("r054a control missing, unchanged or wrong mode: " + path)
    return bad


R056_REVISION = "F12-r056-knowledge-review-action-label"
R056_BASELINE = "8d55b1ae0685f84dee0002ba79afa3abc7bd5da2"
R056_MODIFY = {'app/src/main/java/com/ollamapocket/app/KnowledgeWorkspaceUi.java': ('ffbe64ec90175bbe4c851fb90d381ac63abe334f', '340c1aa1a7e060f6907066fe60f2a805992ddd9a'), 'app/src/main/res/values-b+zh+Hans/strings.xml': ('a6d56309ba22bc42d4a25aa20b9b77a905bda97f', '63209c4cc1f87ea86b7099e76ccb2a72c2254428'), 'app/src/main/res/values-b+zh+Hant/strings.xml': ('be1002f7831203d9a2f15362b2ed2fecda421a46', 'f6e989f739f502ed6d0045996a5c8489c1fe38c1'), 'app/src/main/res/values-ja/strings.xml': ('e38be5897ee125f19081a284a47548cd629d1019', 'fdbd5b6983617e72248b47912c0ae87909cb6b22'), 'app/src/main/res/values-ko/strings.xml': ('9ab67ec2fb01649452891b1d2a1cead3e2cc1626', '49124042eef04c540c77091345e3c28b9e7ed0e8'), 'app/src/main/res/values/strings.xml': ('a29d53f545e7e9e1c191480bf0e901e0ac265574', '6dce2e7991065bd676eda543f224d186a1c14fc0')}
R056_CONTROLS = {'docs/on-hands-native-checkpoint.json': '8999ddeb3b34630e3a4c29c30b633f3f5f4602b8', 'scripts/test_f11_scope.py': 'db58d8808d30e5b26360ff2597227181e0819cdd'}


def audit_r055(prior, after):
    failures=audit(prior,after,frozenset(R055_MODIFY)|frozenset(R055_CONTROLS),frozenset(R055_ADD))
    for path,(old_sha,new_sha) in R055_MODIFY.items():
        if prior.get(path)!=("100644","blob",old_sha) or after.get(path)!=("100644","blob",new_sha):
            failures.append("r055 candidate blob must match the exact reviewed delta: "+path)
    for path,new_sha in R055_ADD.items():
        if path in prior or after.get(path)!=("100644","blob",new_sha):
            failures.append("r055 host fixture identity mismatch: "+path)
    for path,old_sha in R055_CONTROLS.items():
        if prior.get(path)!=("100644","blob",old_sha) or after.get(path,())[:2]!=("100644","blob") or after.get(path)==prior.get(path):
            failures.append("r055 control identity mismatch: "+path)
    return failures


R057_REVISION = "F12-r057-no-matched-knowledge-citation-guidance"
R057_BASELINE = "93868fe4a725987484b9ec9d7403a76640abc067"
R057_MODIFY = {'app/src/main/java/com/ollamapocket/app/KnowledgeWorkspaceUi.java': ('340c1aa1a7e060f6907066fe60f2a805992ddd9a', '75c61473e1fb2904e31e1c25bf5893ab5896a05d'), 'app/src/main/res/values-b+zh+Hans/strings.xml': ('63209c4cc1f87ea86b7099e76ccb2a72c2254428', '0113dac6b823d76804ea591e233918c46914096d'), 'app/src/main/res/values-b+zh+Hant/strings.xml': ('f6e989f739f502ed6d0045996a5c8489c1fe38c1', '09588d5408fa199e79085708fe0c6afad4323d99'), 'app/src/main/res/values-ja/strings.xml': ('fdbd5b6983617e72248b47912c0ae87909cb6b22', '059831e82fb8a65f00cd11acb2778ac6a46593d3'), 'app/src/main/res/values-ko/strings.xml': ('49124042eef04c540c77091345e3c28b9e7ed0e8', '7cc72a4575118847365c2e493306582880e38f0b'), 'app/src/main/res/values/strings.xml': ('6dce2e7991065bd676eda543f224d186a1c14fc0', '16226e90385ee42cdff960b51ed489a5cffc6812')}
R057_CONTROLS = {'docs/on-hands-native-checkpoint.json': 'ecca2cf7dcf81a81b25008a7f1a7bc8884da837e', 'scripts/test_f11_scope.py': 'f96119603e88d2b70eb0c4c2815a42ee5ee1826a'}


R058_REVISION = "F12-r058-model-transfer-stage-guidance"
R058_BASELINE = "d4bb0cabdf4906d509d0c9f7da95980daae0df92"
R058_MODIFY = {'app/src/main/java/com/ollamapocket/app/MainActivity.java': ('1190f0edfa0b5a5c0b1a628573ebc0266a43c75d', '6bc4953c4436df9e897269d20d537226bf0be45c'), 'app/src/main/res/values-b+zh+Hans/strings.xml': ('0113dac6b823d76804ea591e233918c46914096d', '566608b3b911accedcd02951b2a61858e9cdbd4f'), 'app/src/main/res/values-b+zh+Hant/strings.xml': ('09588d5408fa199e79085708fe0c6afad4323d99', 'a1bded02c5999bcb23d8ee9a6cf523bc8bd4941c'), 'app/src/main/res/values-ja/strings.xml': ('059831e82fb8a65f00cd11acb2778ac6a46593d3', '8f442881756819982654b898c93782c5a7a1644f'), 'app/src/main/res/values-ko/strings.xml': ('7cc72a4575118847365c2e493306582880e38f0b', '51c987f2899791552b8f94c8b467fb48bca91311'), 'app/src/main/res/values/strings.xml': ('16226e90385ee42cdff960b51ed489a5cffc6812', 'cf71d286d53ea831a470297de3927ed2835e14d0')}
R058_CONTROLS = {'docs/on-hands-native-checkpoint.json': 'caab3fec215e132d8dd6636151445bf76b2463b4', 'scripts/test_f11_scope.py': '536fa5f41207938d759dd83d802972dd2f134723'}


R059_REVISION = "F12-r059-defer-model-installation-publication"
R059_BASELINE = "a528b1cd0bd85f876552d348db8f55be0fd21252"
R059_MODIFY = {'app/src/main/java/com/ollamapocket/app/MainActivity.java': ('6bc4953c4436df9e897269d20d537226bf0be45c', 'c3c70718dcdf8634737530d4ea622e97bcae8daf')}
R059_CONTROLS = {'docs/on-hands-native-checkpoint.json': '2a3e1ef0e6048f7852c1a328ba959845d0b0c1e4', 'scripts/test_f11_scope.py': 'b218ca9031a0fcc9d59f079303b6ffa9a1042a7a'}


def audit_r056(prior, after):
    failures = audit(prior, after, frozenset(R056_MODIFY) | frozenset(R056_CONTROLS), frozenset())
    for path, (old_sha, new_sha) in R056_MODIFY.items():
        if prior.get(path) != ("100644", "blob", old_sha) or after.get(path) != ("100644", "blob", new_sha):
            failures.append("r056 localized label must match the exact reviewed delta: " + path)
    for path, old_sha in R056_CONTROLS.items():
        if prior.get(path) != ("100644", "blob", old_sha) or after.get(path, ())[:2] != ("100644", "blob") or after.get(path) == prior.get(path):
            failures.append("r056 control identity mismatch: " + path)
    return failures


def audit_r057(prior, after):
    failures = audit(prior, after, frozenset(R057_MODIFY) | frozenset(R057_CONTROLS), frozenset())
    for path, (old_sha, new_sha) in R057_MODIFY.items():
        if prior.get(path) != ("100644", "blob", old_sha) or after.get(path) != ("100644", "blob", new_sha):
            failures.append("r057 no-match copy must match the exact reviewed delta: " + path)
    for path, old_sha in R057_CONTROLS.items():
        if prior.get(path) != ("100644", "blob", old_sha) or after.get(path, ())[:2] != ("100644", "blob") or after.get(path) == prior.get(path):
            failures.append("r057 control identity mismatch: " + path)
    return failures


def audit_r058(prior, after):
    failures = audit(prior, after, frozenset(R058_MODIFY) | frozenset(R058_CONTROLS), frozenset())
    for path, (old_sha, new_sha) in R058_MODIFY.items():
        if prior.get(path) != ("100644", "blob", old_sha) or after.get(path) != ("100644", "blob", new_sha):
            failures.append("r058 model transfer stage guidance must match the exact reviewed delta: " + path)
    for path, old_sha in R058_CONTROLS.items():
        if prior.get(path) != ("100644", "blob", old_sha) or after.get(path, ())[:2] != ("100644", "blob") or after.get(path) == prior.get(path):
            failures.append("r058 control identity mismatch: " + path)
    return failures


def audit_r059(prior, after):
    failures = audit(prior, after, frozenset(R059_MODIFY) | frozenset(R059_CONTROLS), frozenset())
    for path, (old_sha, new_sha) in R059_MODIFY.items():
        if prior.get(path) != ("100644", "blob", old_sha) or after.get(path) != ("100644", "blob", new_sha):
            failures.append("r059 install publication callback must match the exact reviewed delta: " + path)
    for path, old_sha in R059_CONTROLS.items():
        if prior.get(path) != ("100644", "blob", old_sha) or after.get(path, ())[:2] != ("100644", "blob") or after.get(path) == prior.get(path):
            failures.append("r059 control identity mismatch: " + path)
    return failures


def main():
    checkpoint = json.loads(Path(CHECKPOINT).read_text(encoding="utf-8"))
    stage=checkpoint.get("stage")
    if stage not in (STAGE,F12_STAGE):
        print("F11 source scope: NOT_APPLICABLE (different checkpoint)")
        return 0
    baseline=BASELINE if stage==STAGE else F12_BASELINE
    if checkpoint.get("scopeBaseline") != baseline:
        print("Source scope: BLOCKED (baseline identity)")
        return 1
    head = git("rev-parse", "HEAD").decode("ascii").strip()
    git("merge-base", "--is-ancestor", baseline, head)
    before, after = read_tree(baseline), read_tree(head)
    if stage==F12_STAGE:
        git("merge-base", "--is-ancestor", BASELINE, F12_BASELINE)
        failures=audit(read_tree(BASELINE),before)
        if checkpoint.get("revision") == R039_REVISION:
            if checkpoint.get("priorCandidate") != R039_BASELINE:
                print("Source scope: BLOCKED (r039 predecessor identity)")
                return 1
            git("merge-base", "--is-ancestor", F12_BASELINE, R039_BASELINE)
            git("merge-base", "--is-ancestor", R039_BASELINE, head)
            prior=read_tree(R039_BASELINE)
            failures.extend(audit(before,prior,F12_MODIFIABLE,F12_ADDITIONS))
            failures.extend(audit_r039(prior,after))
        elif checkpoint.get("revision") == R040_REVISION:
            if checkpoint.get("priorCandidate") != R040_BASELINE:
                print("Source scope: BLOCKED (r040 predecessor identity)")
                return 1
            git("merge-base", "--is-ancestor", F12_BASELINE, R039_BASELINE)
            git("merge-base", "--is-ancestor", R039_BASELINE, R040_BASELINE)
            git("merge-base", "--is-ancestor", R040_BASELINE, head)
            prior39=read_tree(R039_BASELINE)
            prior40=read_tree(R040_BASELINE)
            failures.extend(audit(before,prior39,F12_MODIFIABLE,F12_ADDITIONS))
            failures.extend(audit_r039(prior39,prior40))
            failures.extend(audit_r040(prior40,after))
        elif checkpoint.get("revision") == R041_REVISION:
            if checkpoint.get("priorCandidate") != R041_BASELINE:
                print("Source scope: BLOCKED (r041 predecessor identity)")
                return 1
            for ancestor, successor in zip((F12_BASELINE,R039_BASELINE,R040_BASELINE,R041_BASELINE),
                                           (R039_BASELINE,R040_BASELINE,R041_BASELINE,head)):
                git("merge-base", "--is-ancestor", ancestor, successor)
            prior39=read_tree(R039_BASELINE)
            prior40=read_tree(R040_BASELINE)
            prior41=read_tree(R041_BASELINE)
            failures.extend(audit(before,prior39,F12_MODIFIABLE,F12_ADDITIONS))
            failures.extend(audit_r039(prior39,prior40))
            failures.extend(audit_r040(prior40,prior41))
            failures.extend(audit_r041(prior41,after))
        elif checkpoint.get("revision") == R042_REVISION:
            if checkpoint.get("priorCandidate") != R042_BASELINE:
                print("Source scope: BLOCKED (r042 predecessor identity)")
                return 1
            for ancestor, successor in zip((F12_BASELINE,R039_BASELINE,R040_BASELINE,R041_BASELINE,R042_BASELINE),
                                           (R039_BASELINE,R040_BASELINE,R041_BASELINE,R042_BASELINE,head)):
                git("merge-base", "--is-ancestor", ancestor, successor)
            prior39=read_tree(R039_BASELINE)
            prior40=read_tree(R040_BASELINE)
            prior41=read_tree(R041_BASELINE)
            failures.extend(audit(before,prior39,F12_MODIFIABLE,F12_ADDITIONS))
            failures.extend(audit_r039(prior39,prior40))
            failures.extend(audit_r040(prior40,prior41))
            prior42=read_tree(R042_BASELINE)
            failures.extend(audit_r041(prior41,prior42))
            failures.extend(audit_r042(prior42,after))
        elif checkpoint.get("revision") in (R043_REVISION,R044_REVISION,R045_REVISION,R046_REVISION,R047_REVISION,R048_REVISION,R049_REVISION,R050_REVISION,R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION):
            revision=checkpoint.get("revision")
            r044=revision in (R044_REVISION,R045_REVISION,R046_REVISION,R047_REVISION,R048_REVISION,R049_REVISION,R050_REVISION,R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r045=revision in (R045_REVISION,R046_REVISION,R047_REVISION,R048_REVISION,R049_REVISION,R050_REVISION,R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r046=revision in (R046_REVISION,R047_REVISION,R048_REVISION,R049_REVISION,R050_REVISION,R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r047=revision in (R047_REVISION,R048_REVISION,R049_REVISION,R050_REVISION,R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r048=revision in (R048_REVISION,R049_REVISION,R050_REVISION,R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r049=revision in (R049_REVISION,R050_REVISION,R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r050=revision in (R050_REVISION,R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r051=revision in (R051_REVISION,R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r052=revision in (R052_REVISION,R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r053=revision in (R053_REVISION,R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r054=revision in (R054_REVISION,R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r054a=revision in (R054A_REVISION,R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r055=revision in (R055_REVISION,R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r056=revision in (R056_REVISION,R057_REVISION,R058_REVISION,R059_REVISION)
            r057=revision in (R057_REVISION,R058_REVISION,R059_REVISION)
            r058=revision in (R058_REVISION,R059_REVISION)
            r059=revision==R059_REVISION
            expected_prior={R043_REVISION:R043_BASELINE,R044_REVISION:R044_BASELINE,R045_REVISION:R045_BASELINE,R046_REVISION:R046_BASELINE,R047_REVISION:R047_BASELINE,R048_REVISION:R048_BASELINE,R049_REVISION:R049_BASELINE,R050_REVISION:R050_BASELINE,R051_REVISION:R051_BASELINE,R052_REVISION:R052_BASELINE,R053_REVISION:R053_BASELINE,R054_REVISION:R054_BASELINE,R054A_REVISION:R054A_BASELINE,R055_REVISION:R055_BASELINE,R056_REVISION:R056_BASELINE,R057_REVISION:R057_BASELINE,R058_REVISION:R058_BASELINE,R059_REVISION:R059_BASELINE}
            if checkpoint.get("priorCandidate") != expected_prior[revision]:
                print("Source scope: BLOCKED (r043/r044/r045/r046/r047/r048/r049/r050/r051/r052/r053/r054/r054a/r055/r056/r057/r058/r059 predecessor identity)")
                return 1
            for ancestor, successor in zip((F12_BASELINE,R039_BASELINE,R040_BASELINE,R041_BASELINE,R042_BASELINE,R043_BASELINE),
                                           (R039_BASELINE,R040_BASELINE,R041_BASELINE,R042_BASELINE,R043_BASELINE,head)):
                git("merge-base", "--is-ancestor", ancestor, successor)
            prior39=read_tree(R039_BASELINE)
            prior40=read_tree(R040_BASELINE)
            prior41=read_tree(R041_BASELINE)
            failures.extend(audit(before,prior39,F12_MODIFIABLE,F12_ADDITIONS))
            failures.extend(audit_r039(prior39,prior40))
            failures.extend(audit_r040(prior40,prior41))
            prior42=read_tree(R042_BASELINE)
            failures.extend(audit_r041(prior41,prior42))
            prior43=read_tree(R043_BASELINE)
            failures.extend(audit_r042(prior42,prior43))
            if r044:
                git("merge-base", "--is-ancestor", R043_BASELINE, R044_BASELINE)
                git("merge-base", "--is-ancestor", R044_BASELINE, head)
                prior44=read_tree(R044_BASELINE)
                failures.extend(audit_r043(prior43,prior44))
                if r045:
                    git("merge-base", "--is-ancestor", R044_BASELINE, R045_BASELINE)
                    git("merge-base", "--is-ancestor", R045_BASELINE, head)
                    prior45=read_tree(R045_BASELINE)
                    failures.extend(audit_r044(prior44,prior45))
                    if r046:
                        git("merge-base", "--is-ancestor", R045_BASELINE, R046_BASELINE)
                        git("merge-base", "--is-ancestor", R046_BASELINE, head)
                        prior46=read_tree(R046_BASELINE)
                        failures.extend(audit_r045(prior45,prior46))
                        if r047:
                            git("merge-base", "--is-ancestor", R046_BASELINE, R047_BASELINE)
                            git("merge-base", "--is-ancestor", R047_BASELINE, head)
                            prior47=read_tree(R047_BASELINE)
                            failures.extend(audit_r046(prior46,prior47))
                            if r048:
                                git("merge-base", "--is-ancestor", R047_BASELINE, R048_BASELINE)
                                git("merge-base", "--is-ancestor", R048_BASELINE, head)
                                prior48=read_tree(R048_BASELINE)
                                failures.extend(audit_r047(prior47,prior48))
                                if r049:
                                    git("merge-base", "--is-ancestor", R048_BASELINE, R049_BASELINE)
                                    git("merge-base", "--is-ancestor", R049_BASELINE, head)
                                    prior49=read_tree(R049_BASELINE)
                                    failures.extend(audit_r048(prior48,prior49))
                                    if r050:
                                        git("merge-base", "--is-ancestor", R049_BASELINE, R050_BASELINE)
                                        git("merge-base", "--is-ancestor", R050_BASELINE, head)
                                        prior50=read_tree(R050_BASELINE)
                                        failures.extend(audit_r049(prior49,prior50))
                                        if r051:
                                            git("merge-base", "--is-ancestor", R050_BASELINE, R051_BASELINE)
                                            git("merge-base", "--is-ancestor", R051_BASELINE, head)
                                            prior51=read_tree(R051_BASELINE)
                                            failures.extend(audit_r050(prior50,prior51))
                                            if r052:
                                                git("merge-base", "--is-ancestor", R051_BASELINE, R052_BASELINE)
                                                git("merge-base", "--is-ancestor", R052_BASELINE, head)
                                                prior52=read_tree(R052_BASELINE)
                                                failures.extend(audit_r051(prior51,prior52))
                                                if r053:
                                                    git("merge-base", "--is-ancestor", R052_BASELINE, R053_BASELINE)
                                                    git("merge-base", "--is-ancestor", R053_BASELINE, head)
                                                    prior53=read_tree(R053_BASELINE)
                                                    failures.extend(audit_r052(prior52,prior53))
                                                    if r054:
                                                        git("merge-base", "--is-ancestor", R053_BASELINE, R054_BASELINE)
                                                        git("merge-base", "--is-ancestor", R054_BASELINE, head)
                                                        prior54=read_tree(R054_BASELINE)
                                                        failures.extend(audit_r053(prior53,prior54))
                                                        if r054a:
                                                            git("merge-base", "--is-ancestor", R054_BASELINE, R054A_BASELINE)
                                                            git("merge-base", "--is-ancestor", R054A_BASELINE, head)
                                                            prior54a=read_tree(R054A_BASELINE)
                                                            failures.extend(audit_r054(prior54,prior54a))
                                                            if r055:
                                                                git("merge-base", "--is-ancestor", R054A_BASELINE, R055_BASELINE)
                                                                git("merge-base", "--is-ancestor", R055_BASELINE, head)
                                                                prior55=read_tree(R055_BASELINE)
                                                                failures.extend(audit_r054a(prior54a,prior55))
                                                                if r056:
                                                                    git("merge-base", "--is-ancestor", R055_BASELINE, R056_BASELINE)
                                                                    git("merge-base", "--is-ancestor", R056_BASELINE, head)
                                                                    prior56=read_tree(R056_BASELINE)
                                                                    failures.extend(audit_r055(prior55,prior56))
                                                                    if r057:
                                                                        git("merge-base", "--is-ancestor", R056_BASELINE, R057_BASELINE)
                                                                        git("merge-base", "--is-ancestor", R057_BASELINE, head)
                                                                        prior57=read_tree(R057_BASELINE)
                                                                        failures.extend(audit_r056(prior56,prior57))
                                                                        if r058:
                                                                            git("merge-base", "--is-ancestor", R057_BASELINE, R058_BASELINE)
                                                                            git("merge-base", "--is-ancestor", R058_BASELINE, head)
                                                                            prior58=read_tree(R058_BASELINE)
                                                                            failures.extend(audit_r057(prior57,prior58))
                                                                            if r059:
                                                                                git("merge-base", "--is-ancestor", R058_BASELINE, R059_BASELINE)
                                                                                git("merge-base", "--is-ancestor", R059_BASELINE, head)
                                                                                prior59=read_tree(R059_BASELINE)
                                                                                failures.extend(audit_r058(prior58,prior59))
                                                                                failures.extend(audit_r059(prior59,after))
                                                                            else:
                                                                                failures.extend(audit_r058(prior58,after))
                                                                        else:
                                                                            failures.extend(audit_r057(prior57,after))
                                                                    else:
                                                                        failures.extend(audit_r056(prior56,after))
                                                                else:
                                                                    failures.extend(audit_r055(prior55,after))
                                                            else:
                                                                failures.extend(audit_r054a(prior54a,after))
                                                        else:
                                                            failures.extend(audit_r054(prior54,after))
                                                    else:
                                                        failures.extend(audit_r053(prior53,after))
                                                else:
                                                    failures.extend(audit_r052(prior52,after))
                                            else:
                                                failures.extend(audit_r051(prior51,after))
                                        else:
                                            failures.extend(audit_r050(prior50,after))
                                    else:
                                        failures.extend(audit_r049(prior49,after))
                                else:
                                    failures.extend(audit_r048(prior48,after))
                            else:
                                failures.extend(audit_r047(prior47,after))
                        else:
                            failures.extend(audit_r046(prior46,after))
                    else:
                        failures.extend(audit_r045(prior45,after))
                else:
                    failures.extend(audit_r044(prior44,after))
            else:
                failures.extend(audit_r043(prior43,after))
        else:
            failures.extend(audit(before,after,F12_MODIFIABLE,F12_ADDITIONS))
    else:
        failures=audit(before,after)
    for failure in failures:
        print(failure)
    changed = sum(before.get(p) != after.get(p) for p in set(before) | set(after))
    print(stage+" exact tracked-tree scope:", "FAIL" if failures else "PASS",
          "changed", changed, "unchanged", len(set(before) & set(after))-sum(
              before[p] != after[p] for p in set(before) & set(after)))
    return int(bool(failures))

if __name__ == "__main__":
    raise SystemExit(main())
