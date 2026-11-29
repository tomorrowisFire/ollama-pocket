"""Validate the selected artwork, shared Android theme and native UI wiring; not a screenshot test."""
from pathlib import Path
import hashlib
import xml.etree.ElementTree as ET
res=Path("app/src/main/res")
src=Path("app/src/main/java/com/ollamapocket/app")
a="{http://schemas.android.com/apk/res/android}"
# User-selected right-hand icon, traced at the original 1254px resolution.
import math
import re
asset=res/"drawable/onhand_approved_icon.xml"
foreground=res/"drawable/onhand_launcher_inset.xml"
assert hashlib.sha256(asset.read_bytes()).hexdigest()=="ea6fc87f399009eb5817b879c65d7e677da534179c2aebf086494a601e59a0d3"
assert hashlib.sha256(foreground.read_bytes()).hexdigest()=="72dafff8cd5e53f885873792221069d19d5fba1ed0ca3e98b41dcb2f9f03c833"
assert not (res/"drawable-nodpi/onhand_approved_icon.webp").exists()
assert not (res/"drawable-nodpi/ic_launcher_foreground.png").exists()
vector=ET.parse(asset).getroot()
layer=ET.parse(foreground).getroot()
assert vector.tag==layer.tag=="vector"
assert vector.get(a+"width")==vector.get(a+"height")=="512dp"
assert layer.get(a+"width")==layer.get(a+"height")=="108dp"
for root in (vector,layer):
    assert root.get(a+"viewportWidth")==root.get(a+"viewportHeight")=="100"
group=layer.find("group")
assert group.get(a+"pivotX")==group.get(a+"pivotY")=="50"
assert group.get(a+"scaleX")==group.get(a+"scaleY")=="0.56"
paths=group.findall("path")
assert [p.get(a+"name") for p in paths]==["arch","AI","hand","word","suffix"]
assert len(vector.findall("path"))==6
for p in paths:
    assert p.get(a+"fillType")=="evenOdd"
    master_path=next(x for x in vector.findall("path") if x.get(a+"name")==p.get(a+"name"))
    assert p.get(a+"pathData")==master_path.get(a+"pathData")
    # All commands in the artwork are absolute M/L/C/Z. A cubic is inside
    # the convex hull of its control points, so this is a conservative bound.
    data=p.get(a+"pathData")
    assert set(re.findall(r"[A-Za-z]",data))<={"M","L","C","Z"}
    coords=[float(x) for x in re.findall(r"-?\d+(?:\.\d+)?",data)]
    assert len(coords)%2==0 and coords
    assert max(math.hypot(x-50,y-50)*.56*1.08 for x,y in zip(coords[::2],coords[1::2]))<33
    assert p.find(".//gradient") is not None
for filename in ("ic_launcher.xml","ic_launcher_round.xml"):
    adaptive=ET.parse(res/"mipmap-anydpi-v26"/filename).getroot()
    assert adaptive.find("foreground").get(a+"drawable")=="@drawable/onhand_launcher_inset"
    assert adaptive.find("background").get(a+"drawable")=="@color/launcher_background"
    fallback=ET.parse(res/"mipmap-anydpi"/filename).getroot()
    assert fallback.get(a+"drawable")=="@drawable/onhand_approved_icon"
    for density in ("mdpi","hdpi","xhdpi","xxhdpi","xxxhdpi"):
        assert not (res/("mipmap-"+density)/(filename[:-4]+".png")).exists()
assert ET.parse(res/"values/launcher_colors.xml").getroot().find("color").text=="#FCF1EA"
manifest=ET.parse("app/src/main/AndroidManifest.xml").getroot().find("application")
assert manifest.get(a+"theme")=="@style/OnHandTheme.Light"
assert manifest.get(a+"icon")=="@mipmap/ic_launcher"
assert manifest.get(a+"roundIcon")=="@mipmap/ic_launcher_round"
theme=ET.parse(res/"values/onhand_brand_theme.xml").getroot()
colors={e.get("name"):e.text for e in theme.findall("color")}
styles={e.get("name"):{i.get("name"):i.text for i in e.findall("item")} for e in theme.findall("style")}
policy=(src/"WorkbenchVisualPolicy.java").read_text()
for mode in ("Light","Dark"):
    lower=mode.lower()
    activity=styles["OnHandTheme."+mode];dialog=styles["OnHandDialog."+mode]
    assert activity["android:alertDialogTheme"]=="@style/OnHandDialog."+mode
    for key in ("android:colorAccent","android:textColorPrimary","android:textColorSecondary","android:colorControlActivated"):
        assert activity[key]==dialog[key],(mode,key)
    for token in ("canvas","surface","ink","muted","accent","focus"):
        assert "0xff"+colors["onhand_"+token+"_"+lower][1:].lower() in policy
    assert dialog["android:windowBackground"]=="@drawable/onhand_dialog_"+lower
    panel=ET.parse(res/"drawable"/("onhand_dialog_"+lower+".xml")).getroot()
    assert panel.find("./shape/corners").get(a+"radius")=="24dp"
main=(src/"MainActivity.java").read_text()
for required in ("BG=p.canvas","BUBBLE=p.bubble","brandSection(content,R.string.brand_model_filters",
    "brandSection(content,R.string.brand_app_preferences","brandSection(content,R.string.display",
    "brandSection(content,R.string.local_inference","brandSection(content,R.string.privacy",
    "OnHandGlyphs.tile(this,glyph)",
    "iconAction(sendButton,OnHandGlyphs.Kind.SEND)","OnHandGlyphs.refresh(v)"):
    assert required in main,required
# F10A59: chat-first home replaces the large hero and six descriptive cards.
starter=main.split("private Button starterChip(",1)[1].split("private void openKnowledgeWorkspace()",1)[0]
for required in ("ChatWorkspacePolicy.starterMinHeightDp()", "chip.setMinimumWidth(dp(48))",
    "chip.setSingleLine(false)", "chip.setEllipsize(null)", "WorkbenchStyle.quickAction(this,chip)",
    "OnHandGlyphs.label(chip,glyph,false)", 'chip.setContentDescription(detail.isEmpty()?title:title+" · "+detail)',
    "chip.setOnClickListener(v->action.run())"):
    assert required in starter,required
home=main.split("private void populateStarterCards(",1)[1].split("private void setChatBusy(",1)[0]
for required in ("R.string.workspace_starter_write,R.string.workspace_starter_docs",
    "R.string.integration_vision,R.string.workspace_starter_automation",
    "ChatWorkspacePolicy.STARTER_COUNT","pickVisionForAutomation()",
    "chooseDocumentBatch(loadedHistoryScope)","openLocalAutomation()"):
    assert required in home,required
assert "R.string.workspace_starter_plan" not in home and "R.string.workspace_starter_code" not in home
assert "brandArtwork(68)" not in main
assert "messages.setGravity(Gravity.CENTER_VERTICAL)" in main
assert "refreshStarterVisibility();messages.removeAllViews();messages.setGravity(Gravity.TOP)" in main
tools=main.split("private void showChatActions()",1)[1].split("private View workbenchCard(",1)[0]
assert "() ->fillStarter" not in tools
for required in ("()->fillStarter(getString(R.string.example_plan))", "()->fillStarter(getString(R.string.example_code))",
    "this::openCloud","Math.min(g*3+3,titles.length)","closeWorkbench();actions[index].run()"):
    assert required in tools,required
for f in ("AutomationUi.java","ProjectWorkspaceUi.java","KnowledgeWorkspaceUi.java","DocumentBatchUi.java","VoiceModelsUi.java","CloudChatPanel.java"):
    source=(src/f).read_text()
    assert "WorkbenchStyle." in source and "WorkbenchWindow.fit(" in source,f
assert "WorkbenchStyle.dialogActions(owner,dialog)" in (src/"WorkbenchWindow.java").read_text()
dialog=(src/"WorkbenchStyle.java").read_text().split("static void dialogActions(",1)[1].split("static TextView fieldLabel(",1)[0]
for required in ("p.dialogInk(positive,true)","p.dialogFill(false)","p.dialogFill(true)","p.dialogRipple()",
    "android.R.attr.state_focused","android.R.attr.state_enabled","b.setPaddingRelative(start,top,end,bottom)",
    "b.setMinimumWidth(Math.max(b.getMinimumWidth(),dp(a,WorkbenchVisualPolicy.MIN_TARGET_DP)))"):
    assert required in dialog,required
for forbidden in ("setOnClickListener(","setOnDismissListener(","setText(","dismiss()","setEnabled(","setVisibility("):
    assert forbidden not in dialog,forbidden
# F10A49: local tools are adjacent to the draft; no top-header duplicate or new transmission route.
chat=main.split("private void createChatPage()",1)[1].split("private void showChatActions()",1)[0]
assert "rowItem(modelRow,chatActionsButton" not in chat
assert chat.count("chatActionsButton=button(")==1
assert "rowItem(composerActions,chatActionsButton,0,4)" in chat
assert chat.index("rowItem(composerActions,attachFileButton")<chat.index("rowItem(composerActions,chatActionsButton")<chat.index("rowItem(composerActions,voiceButton")<chat.index("rowItem(composerActions, sendButton")
assert "chatActionsButton.setOnClickListener(v->showChatActions())" in chat
assert "chatActionsButton.setContentDescription(getString(R.string.chat_actions))" in chat
assert "composerActionScroll.setFillViewport(true)" in chat
assert "composerActionScroll.addView(composerActions,new FrameLayout.LayoutParams(-2,-2))" in chat
assert "composer.addView(composerActionScroll,lp(-2,-2))" in chat
assert "composerActionScroll.setLayoutParams(lp(stacked?-1:-2,-2))" in main
attachment=main.split("private void pickChatAttachment()",1)[1].split("private void chooseDocumentBatch(",1)[0]
assert attachment.count("getString(R.string.integration_vision)")==2
assert "else if(w==3){if(scope.equals(loadedHistoryScope)&&ownsLoadedScope())pickVisionForAutomation();}" in attachment
assert "else if(w==4)removeLastAttachment();" in attachment
assert "guestOnly||cloudMode||isUiBusy()||!historyReadable||!ownsLoadedScope()" in attachment
# F12: every expanded batch starts from a mode-bound, explicitly rewarded workspace.
assert "createChatModes();" in chat
assert "localChatContent.setVisibility(visible&&!deepMode?View.VISIBLE:View.GONE)" in main
assert "deepChatContent.setVisibility(visible&&deepMode?View.VISIBLE:View.GONE)" in main
assert "ads.requestDeepReward(this::rewardScopeEligible" in main
assert "if(!deepAuthorized()){refreshDeepMode();return;}" in main
assert "if(!deepMode||!deepAuthorized()||guestOnly||cloudMode||isUiBusy()" in main
assert "InputStream in=new AttachmentText.BoundedSource(raw,cap)" in main
assert "DeepChatPolicy.normalLimit(pdf||image||office)" in main
assert "if(deepMode||normalAttachmentPresent())" in main
deep_batch=(src/"DocumentBatchUi.java").read_text()
assert deep_batch.count("if(!startAuthorized.getAsBoolean()){toast(R.string.deep_locked);return;}")==3
assert "active.run(plan,update)" in deep_batch and "active.resume(plan,previous,update)" in deep_batch
assert "resumePrefix()!=previous||analyzed!=plan||!DocumentBatchPolicy.canResume(plan,previous)" in deep_batch
assert "resumeBatch.setEnabled(idle&&DocumentBatchPolicy.canResume(analyzed,resumePrefix()))" in deep_batch
assert "DocumentBatchPolicy.advanceResumePrefix(plan,previous,finished)" in deep_batch
assert "if(advanced!=previous){resumeCheckpoint=advanced;resumeProgressReport=terminalReport;}" in deep_batch
assert "reviewed.progressJson(snapshot())" in deep_batch
assert "resumeCheckpoint=null;resumeProgressReport=null;" in deep_batch
assert "sources=null;result=null;resumeCheckpoint=null;analyzed=null;followSession=null;" in deep_batch
assert "DocumentBatchPolicy.acceptReplacement(result,finished)" in deep_batch
assert "new DocumentBatchReport(plan,finished,model,terminalReason" in deep_batch
assert "restorePreviousReport(" in deep_batch
assert "if(!startAuthorized.getAsBoolean()){toast(R.string.deep_follow_expired);return;}" in deep_batch
assert "active.runFollowUp(request)" in deep_batch

# F12 r016: private session UI must preserve the existing inference/reward boundary.
saved_entry=main.split("private void openSavedDocumentBatch(",1)[1].split("private void chooseAttachmentRange(",1)[0]
assert "documentBatch.showSaved();" in saved_entry and "this::deepAuthorized" in saved_entry
assert "ownsLoadedScope()" in saved_entry and "model.equals(currentModel)" in saved_entry
assert "deepSavedButton.setEnabled(!busy);" in main
saved_screen=deep_batch.split("void showSaved(){",1)[1].split("private void openScreen(",1)[0]
assert "startAuthorized.getAsBoolean()" not in saved_screen
save_private=deep_batch.split("private void savePrivateSession(){",1)[1].split("private boolean privateUiReady()",1)[0]
assert "confirm(title,s(R.string.deep_session_save_notice)" in save_private
assert "DeepSessionPayload.encode(published,extra,session)" in save_private
assert "DeepSessionAndroidStorage.open(owner,id,expected==null)" in save_private
assert "store.write(expected,payload)" in save_private and "java.util.Arrays.fill(payload,(byte)0)" in save_private
assert "savedSessionRevision!=previousRevision" in save_private and "session.count()!=turns" in save_private
assert save_private.index("DeepSessionSaveRecovery.capture(id,expected,payload)") < save_private.index("store.write(expected,payload)")
assert "if(uncertainSave!=null){reviewPendingPrivateSave();return;}" in save_private
recovery_private=deep_batch.split("private void reviewPendingPrivateSave(",1)[1].split("private boolean privateUiReady(",1)[0]
assert "DeepSessionAndroidStorage.open(owner,receipt.workspace,false)" in recovery_private
assert "DeepSessionSaveRecovery.inspect(receipt,receipt.workspace,saved.revision(),payload)" in recovery_private
assert "uncertainSave!=receipt" in recovery_private
assert "store.write(" not in recovery_private and "discardReviewed(" not in recovery_private
assert "case CONFLICT:" in recovery_private and "confirm(R.string.deep_session_recovery_conflict," in recovery_private

catalog_private=deep_batch.split("private int privateSessionSizeLabel(",1)[1].split("private void readPrivateSession(",1)[0]
assert "catalog.entries()" in catalog_private
assert "entry.workspace" in catalog_private and "entry.modifiedMillis" in catalog_private
assert "formatFileSize(owner,entry.bytes)" in catalog_private
assert "(!discard&&!entry.canRestore())||(discard&&!entry.canReviewDiscard())" in catalog_private
assert "reviewPrivateDiscard(entry.workspace);else readPrivateSession(entry.workspace)" in catalog_private
assert "DeepSessionPayload.decode(" not in catalog_private and "DeepSessionAndroidStorage.open(" not in catalog_private
restore_private=deep_batch.split("private void readPrivateSession(",1)[1].split("private void reviewPrivateDiscard(",1)[0]
assert "DeepSessionAndroidStorage.open(owner,id,false)" in restore_private
assert "DeepSessionPayload.decode(payload)" in restore_private
assert "R.string.deep_session_read_failed" in restore_private
assert "if(!model.equals(published.model))" in restore_private
assert "confirm(R.string.deep_session_restore," in restore_private
assert "verifyPrivateRestore(loaded)" in restore_private
verified_restore=deep_batch.split("private void verifyPrivateRestore(",1)[1].split("private void applyPrivateSession(",1)[0]
assert "DeepSessionAndroidStorage.open(owner,loaded.id,false)" in verified_restore
assert verified_restore.index("store.verifyReviewed(loaded.revision)") < verified_restore.index("applyPrivateSession(verified)")
assert "cancelRequested||!privateUiReady()||!emptyPrivateWorkspace()" in verified_restore
assert "store.write(" not in verified_restore and "discardReviewed(" not in verified_restore
# F12 r021: the UI count is advisory; enforce the same admission in the locked store.
private_store=(src/"DeepSessionCheckpointStore.java").read_text()
private_catalog=(src/"DeepSessionCheckpointCatalog.java").read_text()
assert re.search(r"MAX_ENTRIES=100,MAX_DIRECTORY_ITEMS=1024",private_store)
assert re.search(r"MAX_ENTRIES=100,MAX_DIRECTORY_ITEMS=1024",private_catalog)
private_write=private_store.split("byte[] write(",1)[1].split("void delete(",1)[0]
assert private_write.index("return locked(")<private_write.index("requireRevision(revision)")<private_write.index("if(revision==null)requireCreateCapacity()")<private_write.index("DeepSessionCheckpointCipher.seal(")
# F12 r023: only reviewed cleanup may consume the single crash-recovery overflow slot.
assert private_write.index("if(revision==null)requireCreateCapacity()")<private_write.index("else requireStagingCapacity()")<private_write.index("DeepSessionCheckpointCipher.seal(")
staging_capacity=private_store.split("private void requireStagingCapacity()",1)[1].split("private void requireRevision(",1)[0]
assert "++seen>MAX_DIRECTORY_ITEMS" in staging_capacity
private_cleanup=(src/"DeepSessionOrphanCleanup.java").read_text()
assert "MAX_SCAN=1024,MAX_RECOVERY_SCAN=MAX_SCAN+1,MAX_RESULTS=100" in private_cleanup
assert "++scanned>MAX_RECOVERY_SCAN" in private_cleanup
assert "scanned>MAX_SCAN&&names.isEmpty()" in private_cleanup

assert "if(!privateUiReady()||!emptyPrivateWorkspace())return;" in restore_private
assert "resumeCheckpoint=extra==null?null:extra.result" in restore_private
assert "followSession=loaded.value.dialogue" in restore_private
assert "savedSessionRevision=loaded.revision.clone()" in restore_private
assert not any(token in restore_private for token in ("active.run(", "active.resume(", "runFollowUp(", "requestDeepReward(", "store.write("))
discard_private=deep_batch.split("private void reviewPrivateDiscard(",1)[1].split("private void exportResumeProgress(",1)[0]
assert discard_private.index("catalog.inspect(id)") < discard_private.index("confirm(R.string.deep_session_delete,") < discard_private.index("catalog.discardReviewed(review)")
assert "removed.equals(savedSessionId)" in discard_private
staging_private=deep_batch.split("private void reviewOrphanStaging(",1)[1].split("private void exportResumeProgress(",1)[0]
assert staging_private.index("cleanup.inspect(name)") < staging_private.index("confirm(R.string.deep_session_cleanup,") < staging_private.index("cleanup.discardReviewed(review)")
assert "DeepSessionAndroidStorage.orphanCleanup(owner)" in staging_private
assert "savedSessionId=" not in staging_private and "store.write(" not in staging_private
assert "cleanupStaging=button(sessionActions.body,R.string.deep_session_cleanup,this::browseOrphanStaging)" in deep_batch

session_keys=set(re.findall(r"R\.string\.(deep_session_[a-z_]+)",main+deep_batch))
assert len(session_keys)==36
for locale in ("values","values-ko","values-ja","values-b+zh+Hans","values-b+zh+Hant"):
    strings=ET.parse(res/locale/"strings.xml").getroot().findall("string")
    names=[e.get("name") for e in strings if e.get("name","").startswith("deep_session_")]
    assert set(names)==session_keys and len(names)==len(session_keys),locale
    assert all(e.text and e.text.strip() for e in strings if e.get("name") in session_keys),locale

# F12 r010: explicit local workspace renewal; no automatic new inference.
assert "batch.beginReward()" in main and "batch.rewardRequestValid()" in main
assert "documentBatch.suspendForReward(ads!=null&&ads.rewardDisplayed())" in main
assert "documentBatch.resumeReward()" in main
assert "DeepChatPolicy.WorkspaceReward reward=" in deep_batch
assert "reward.preservePause(sdkShowing" in deep_batch
assert "R.string.deep_workspace_reward_notice" in deep_batch
assert "rewardHandler.postDelayed(rewardExpiry,DeepChatPolicy.REWARD_FLOW_MILLIS)" in deep_batch
assert "workspaceRewardReady()" in (src/"AdSupport.java").read_text()

assert "followSession!=session||!session.current(request)" in deep_batch
assert "session.commit(request,answer)" in deep_batch
assert "R.string.deep_follow_review_notice" in deep_batch and "request.prompt" in deep_batch
assert "DeepDialogueExport.prepare(reviewed)" in deep_batch
assert "ProjectReportHandoff.compactOf(snapshot())" in deep_batch
assert "ProjectReportHandoff.ofDialogue(reviewed)" in deep_batch
assert "ProjectReportHandoff.compactDialogue(reviewed)" in deep_batch
assert "R.string.deep_follow_project_compact_notice" in deep_batch
assert "requested.valid.size()>MAX_EVIDENCE" in (src/"DeepFollowUpPolicy.java").read_text()
assert "R.string.batch_compact_project_notice" in deep_batch
assert deep_batch.index("DocumentBatchPolicy.InputBudget budget=new") < deep_batch.index("// Reject known oversized selections")
assert "check();budget.check();return out;" in deep_batch
assert "R.string.deep_follow_save_json" in deep_batch
assert "reviewed.count()==revision&&eligible.getAsBoolean()" in deep_batch
assert "if(ads!=null)ads.onWindowFocus(focused)" in main
assert "DEEP_ACCESS.suppressAppOpen(SystemClock.elapsedRealtime())" in (src/"AdSupport.java").read_text()
assert "new AttachmentText.BoundedSource(input,DeepChatPolicy.NORMAL_STRUCTURED_BYTES)" in (src/"AutomationUi.java").read_text()
vision=main.split("void pickVisionForAutomation()",1)[1].split("private void openPickedVision()",1)[0]
assert "guestOnly||cloudMode||isUiBusy()||activeTab!=0" in vision and "visionPickerPending" in vision
assert "Intent.ACTION_OPEN_DOCUMENT" in vision and "PICK_VISION" in vision
for locale in ("values","values-ko","values-ja","values-b+zh+Hans","values-b+zh+Hant"):
    strings=ET.parse(res/locale/"strings.xml").getroot()
    assert strings.find("string[@name='integration_vision']").text
# F10A67: all four actual selectors share one measured, scrollable line.
filter_layout=main.split("private void addModelFilter(",1)[1].split("private void createModelPage()",1)[0]
for required in ("params.setMarginEnd(dp(WorkspaceLayoutPolicy.FILTER_GAP_DP))",
    "line.addView(filter,params)","paint.measureText(value)","WorkspaceLayoutPolicy.filterChipWidthPx(",
    "filter.getPaddingStart()+filter.getPaddingEnd()","params.width!=width","filter.setLayoutParams(params)"):
    assert required in filter_layout,required
for forbidden in ("setAdapter(","setSelection(","setOnItemSelectedListener(","removeView("):
    assert forbidden not in filter_layout,forbidden
# F10A51: shared status precedence and contrast in both grid/list renderers.
status=main.split("private WorkbenchVisualPolicy.ModelStatus modelCardStatus(",1)[1].split("private LinearLayout buildModelTile(",1)[0]
assert "item.id.equals(downloadingCardId)&&pullBusy" in status
assert "p.modelStatusInk(status)" in status and "p.modelStatusFill(status)" in status
assert "modelCardStatusLabel(status)" in status and "R.string.model_recommend_mark" in status
grid=main.split("private LinearLayout buildModelTile(",1)[1].split("private LinearLayout buildModelListRow(",1)[0]
listing=main.split("private LinearLayout buildModelListRow(",1)[1].split("private void updateTileDownloadProgress()",1)[0]
for block,compact in ((grid,"true"),(listing,"false")):
    assert "modelCardStatus(item,selected)" in block
    assert "modelCardAccessibility(item,cardStatus)" in block
    assert "modelStatusBadge(cardStatus,"+compact+")" in block
    assert "card.setOnClickListener(v->activateTile(item))" in block
    assert "tileDownloadBars.put(item.id,progress)" in block
# F10A52: one font-aware budget for grouped and ungrouped grids, no forced minimum width.
assert "uiTextScale*Math.max(1f,getResources().getConfiguration().fontScale)" in main.split("private int modelCardMinimumPx()",1)[1].split("private LinearLayout buildModelTile(",1)[0]
assert main.count("minCard=modelCardMinimumPx()")==2
assert main.count("WorkspaceLayoutPolicy.modelCardHeightPx(sidePx,minCard)")==2
assert "Math.max(dp(110),(space-gap*(columns-1))/columns)" not in main
assert "TextView variant=text(exact,11,secondary,false)" in grid
assert "variant.setEllipsize(TextUtils.TruncateAt.MIDDLE)" in grid
assert "title.setMaxLines(2)" in listing and "details.setSingleLine(false);details.setEllipsize(null)" in listing
# F10A53: isolated popup, cloud form and spinner integration; no new transmission path.
window=(src/"WorkbenchWindow.java").read_text()
assert "fit(owner,dialog,false)" in window and "fit(owner,dialog,true)" in window
assert "compact?WorkbenchLayoutPolicy.compactDialogWidthDp(usableDp,scale):WorkbenchLayoutPolicy.dialogWidthDp(usableDp,scale)" in window
for filename,targets in (("OllamaQuantPicker.java",("loading","picker","help")),("OllamaFamilyPicker.java",("loading","chooser","errorDialog"))):
    picker=(src/filename).read_text()
    for target in targets:
        assert "WorkbenchWindow.fitCompact(activity,"+target+")" in picker
    assert ".setOnDismissListener(" in picker and ".setOnCancelListener(" in picker
cloud=(src/"CloudChatActivity.java").read_text()
assert "OnHandGlyphs.spinner(provider)" in cloud
assert "WorkbenchStyle.fieldLabel(this,parent,label,field)" in cloud
for field,label in (("model","cloud_model"),("key","cloud_key"),("prompt","cloud_prompt")):
    assert "addLabeledField(fields,"+field+",R.string."+label+")" in cloud
for required in ("FLAG_SECURE","TYPE_TEXT_VARIATION_PASSWORD","key.setSaveEnabled(false)","View.IMPORTANT_FOR_AUTOFILL_NO",
    "setPositiveButton(R.string.send,(d,w)->request(p,id,token,q))","WorkbenchWindow.fitCompact(this,confirmation)","key.setText(\"\")"):
    assert required in cloud,required
glyph=(src/"OnHandGlyphs.java").read_text().split("static void spinner(Spinner view)",1)[1].split("static void refresh(View v)",1)[0]
for required in ("state_enabled","state_focused","spinnerSurface(c,p.field,p.focus,2)","setLayerInsetRelative(","setPaddingRelative(","setMinimumHeight(dp(c,48))"):
    assert required in glyph,required
for forbidden in ("setAdapter(","setSelection(","setOnItemSelectedListener("):
    assert forbidden not in glyph,forbidden
# F10A54: synchronize card status semantics and live/history cloud presentation.
assert "case DOWNLOADING:return modelDownloadStatusLabel();" in main
assert main.count("registerModelDownloadAccessibility(item,card);")==2
assert "tileDownloadAccessibility.clear();" in main
a11y=main.split("private void registerModelDownloadAccessibility(",1)[1].split("private TextView modelStatusBadge(",1)[0]
assert "if(!TextUtils.equals(card.getContentDescription(),next))card.setContentDescription(next)" in a11y
progress=main.split("private void updateTileDownloadProgress()",1)[1].split("/** Search both providers",1)[0]
for required in ("String next=modelDownloadStatusLabel()", "if(!TextUtils.equals(status.getText(),next))", "tileDownloadAccessibility.get(downloadingCardId)", "if(refreshAccessibility!=null)refreshAccessibility.run()"):
    assert required in progress,required
panel=(src/"CloudChatPanel.java").read_text()
for required in ("TextView text=conversationText(user,true)", "TextView question=conversationText(true,false)",
    "TextView partial=conversationText(false,true)", "TextView fragment=conversationText(false,true)", "p.text,p.field,scale",
    "status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE)",
    "conversations.setContentDescription(getResources().getString(R.string.cloud_conversations))",
    "cloudHeaderParams(hs,true)", "cloudHeaderParams(hs,false)",
    "content.setAutoLinkMask(0)", "content.setTextIsSelectable(false)", "content.setSaveEnabled(false)",
    "request(p,id,target,q,s,revision,messages)"):
    assert required in panel,required
assert "showAction(dialog);WorkbenchWindow.fit(owner,dialog)" not in panel
# F10A55: table typography, heading hierarchy and compact settings selections.
rich=(src/"ChatRichView.java").read_text()
for required in ("card.addView(heading,new LinearLayout.LayoutParams(-1,-2))","heading.setAccessibilityHeading(true)",
    "cell.setAccessibilityHeading(true)","WorkbenchLayoutPolicy.tableColumnWidthDp(len,combinedScale)",
    "horizontal(c,table)","SensitiveClipboard.text(","ChatBlocks.spreadsheetTsv(b)"):
    assert required in rich,required
assert "header.addView(heading" not in rich
assert "WorkbenchWindow.fitCompact(this,dialog)" in main.split("private void showCompactSettingsDialog(",1)[1].split("private void chooseWorkspaceMode()",1)[0]
for control in ("theme","cityChoice","typeSize","license"):
    assert control+".setOnClickListener(v->showCompactSettingsDialog(new AlertDialog.Builder(this)" in main
assert "showCompactSettingsDialog(new AlertDialog.Builder(this).setTitle(R.string.workspace_mode)" in main
# F10A56: native chart presentation, no change to typed export or clipboard safeguards.
chart=(src/"ChartArtifactView.java").read_text()
for required in ("new ChartPlotPolicy.Axis(minimum,maximum)","axis.y(0)*span","axis.y(chart.points.get(i).value)*span",
    "palette.primary,palette.muted","frame.setColor(palette.surface)","WorkbenchStyle.button((android.app.Activity)c,b,label)",
    "b.setTextSize(13*scale)","chart::csv","chart::html","SensitiveClipboard.text(",
    "plot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO)","table.setTextIsSelectable(true)"):
    assert required in chart,required
assert "h/2" not in chart and "setAlpha(100)" not in chart
rich_action=rich.split("private static Button action(",1)[1].split("private static void section(",1)[0]
assert rich_action.index("WorkbenchStyle.button(")<rich_action.index("b.setTextSize(13*scale)")
glyph_source=(src/"OnHandGlyphs.java").read_text()
for resource in ("chat_copy_math","chat_copy_spreadsheet","integration_copy_csv","integration_copy_html"):
    assert "id==R.string."+resource in glyph_source
# F10A57: voice cards and status-aware native glyphs, no change to storage or consent.
voice=(src/"VoiceModelsUi.java").read_text()
for required in ("WorkbenchStyle.card(owner,section,false)","OnHandGlyphs.accentLabel(name,OnHandGlyphs.Kind.MIC)",
    "AdaptiveAnswerActions actions=new AdaptiveAnswerActions(owner)","WorkbenchWindow.fitCompact(owner,child)",
    "palette.dangerText:palette.modelStatusInk(visual)","row.install.setEnabled(!busy&&!present&&supported)",
    "row.remove.setEnabled(!busy&&present)","setPositiveButton(R.string.voice_model_download_agree,(d,w)->run(model,false))",
    "setPositiveButton(R.string.voice_model_remove,(d,w)->run(model,true))","store.install(model,operation::get",
    "store.cancelPendingInstall()","OPEN.get(owner)==this"):
    assert required in voice,required
for required in ("d.labelColors=v.getTextColors()","d.setState(v.getDrawableState())",
    "labelColors.getColorForState(state,labelColors.getDefaultColor())","Math.round(alpha*stateAlpha/255f)",
    "id==R.string.voice_model_install","id==R.string.voice_model_remove","id==R.string.voice_model_license"):
    assert required in glyph_source,required
assert "assert " not in voice
# F10A58: independent workbench confirmation and attachment presentation scope.
for filename in ("ProjectWorkspaceUi.java","KnowledgeWorkspaceUi.java"):
    source=(src/filename).read_text()
    assert "secure(d);d.show();secure(d);WorkbenchWindow.fitCompact(owner,d)" in source,filename
    assert "confirmation==x&&!WORK.busy())action.run()" in source,filename
batch=(src/"DocumentBatchUi.java").read_text()
batch_confirm=batch.split("private void confirm(",1)[1].split("private DocumentBatchPolicy.Result resumePrefix()",1)[0]
assert "d.show();secure(d);WorkbenchWindow.fit(owner,d);" in batch_confirm
assert "visible()&&dialog==screen&&confirmation==x&&!busy())action.run()" in batch_confirm
assert "chooser.show();secure(chooser);WorkbenchWindow.fitCompact(owner,chooser)" in batch
assert "visible()&&dialog==screen&&confirmation==x&&!busy())action.run()" in batch
assert main.count("WorkbenchWindow.fitCompact(this,d);d.getButton(AlertDialog.BUTTON_POSITIVE)")==2
assert main.count("OnHandGlyphs.spinner(encoding);WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_encoding,encoding)")==2
for required in ("WorkbenchWindow.fitCompact(this,confirmation)","WorkbenchWindow.fitCompact(this,chooser)",
    "WorkbenchWindow.fitCompact(this,setup)","WorkbenchWindow.fitCompact(this,copyReview)",
    "WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_segment,segment)",
    "WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_pdf_first,page)",
    "WorkbenchStyle.fieldLabel(this,panel,R.string.attachment_ocr_page,page)",
    "OnHandGlyphs.spinner(language)","WorkbenchWindow.fit(this,dialog);\n        saveKnowledge.setOnClickListener",
    "SensitiveClipboard.text(preview.sourceName()"):
    assert required in main,required
# F10A59R1: top-right new chat pictogram and model identity subtitle.
assert "iconAction(fresh,OnHandGlyphs.Kind.NEW_CHAT)" in main
assert "fresh.setContentDescription(getString(R.string.new_chat))" in main
assert "fresh.setTooltipText(getString(R.string.new_chat))" in main
assert "fresh.setOnClickListener(v -> newChat())" in main
assert "newChatShortcut.setText(" not in main
assert "topPageSubtitle=text(getString(R.string.coop_select_model),12,MUTED,false)" in main
header=main.split("void refreshChatHeader(){",1)[1].split("private void fillStarter(",1)[0]
for required in ("cloudPanel.selectedModelName()", "knownModels.contains(currentModel)",
    "getString(cloudMode?R.string.coop_select_model:R.string.models)", "topPageSubtitle.setText(label)",
    "topPageSubtitle.setTooltipText(selected.isEmpty()?null:selected)"):
    assert required in header,required
assert "currentSessionId()" not in header and "getPreferences(" not in header
assert "modelChooser" not in main
assert "if (messages == null) return;\n        refreshChatHeader();" in main
cloud=(src/"CloudChatPanel.java").read_text()
assert "String selectedModelName(){return model;}" in cloud
assert "if(active&&owner instanceof MainActivity)((MainActivity)owner).refreshChatHeader();" in cloud
new_glyph=(src/"OnHandGlyphs.java").read_text().split("case NEW_CHAT:",1)[1].split("case MORE:",1)[0]
assert "bubble.close();c.drawPath(bubble,pen)" in new_glyph
assert "line(c,12,7.5f,12,14.5f);line(c,8.5f,11,15.5f,11)" in new_glyph
for locale in ("values","values-ko","values-ja","values-b+zh+Hans","values-b+zh+Hant"):
    assert ET.parse(res/locale/"strings.xml").getroot().find("string[@name='coop_select_model']").text
# F10A60: single-surface composer, stateful circular actions and compact tools.
composer_skin=main.split("private void styleLocalComposer()",1)[1].split("private void createChatPage()",1)[0]
for required in ("WorkbenchStyle.composerSurface(this,chatComposer,chatInput.hasFocus())",
    "WorkbenchStyle.composerInput(this,chatInput)","attachFileButton,chatActionsButton,voiceButton",
    "sendButton,stopChatButton","WorkbenchStyle.composerAction(this,action,false)","WorkbenchStyle.composerAction(this,action,true)"):
    assert required in composer_skin,required
assert "chatInput.setOnFocusChangeListener((v,focused)->WorkbenchStyle.composerSurface(this,chatComposer,focused))" in main
assert "styleLocalComposer(); // Restore stateful colors" in main
composer_style=(src/"WorkbenchStyle.java").read_text().split("static void composerSurface(",1)[1].split("static void settingValue(",1)[0]
for required in ("input.setBackgroundColor(Color.TRANSPARENT)","p.composerActionFill(primary,false)",
    "p.composerActionInk(primary,true)","p.composerActionFocus(primary)","state_focused","state_enabled","OnHandGlyphs.refresh(button)"):
    assert required in composer_style,required
for forbidden in ("setOnClickListener(","setEnabled(","setText(","setFilters("):
    assert forbidden not in composer_style,forbidden
tool_row=main.split("private View workbenchCard(",1)[1].split("private void addModelFilter(",1)[0]
assert "card=row()" in tool_row and "card.setMinimumHeight(dp(56))" in tool_row
assert "margin(caption,labels,3,0)" in tool_row and 'card.setContentDescription(title+" · "+detail)' in tool_row
assert "card.setOnClickListener(v->action.run())" in tool_row
# F10A61: flat section hierarchy and non-destructive detailed-filter disclosure.
flat_section=main.split("private LinearLayout brandSection(",1)[1].split("private void createUi()",1)[0]
assert "section.setBackground(" not in flat_section
assert "margin(sectionTitle(title,glyph),section,0,6)" in flat_section
nav_style=(src/"WorkbenchStyle.java").read_text().split("static void navigationRow(",1)[1].split("static void settingValue(",1)[0]
for required in ("p.canvas","p.disabledText","p.focus","state_focused","state_enabled",
    "b.setSingleLine(false)","b.setEllipsize(null)","b.setMinimumHeight(Math.max(",
    "b.setMinimumWidth(Math.max(","OnHandGlyphs.refresh(b)"):
    assert required in nav_style,required
for forbidden in ("setOnClickListener(","setEnabled(","setText(","setVisibility(","setSelected("):
    assert forbidden not in nav_style,forbidden
assert "for(Button button:flatNavigationButtons)WorkbenchStyle.navigationRow(this,button)" in main
model_page=main.split("private void createModelPage()",1)[1].split("private void createServerPage()",1)[0]
assert "modelFilterDetails" not in main and "responsiveModelFilterPair(" not in main
assert 'selectedSource="전체에서 찾기", selectedSort="추천 순"' in main
assert "sourceFilter.setAdapter(makeFilterAdapter(" in model_page
assert "sortFilter.setAdapter(makeFilterAdapter(" in model_page
assert "margin(modelSearchStatus,searchPanel,0,8)" in model_page
order=["addModelFilter(filterRow,sourceFilter,0)","addModelFilter(filterRow,sortFilter,1)",
    "addModelFilter(filterRow,familyFilter,2)","addModelFilter(filterRow,quantizationFilter,3)"]
assert [model_page.index(x) for x in order]==sorted(model_page.index(x) for x in order)
assert "modelFilterStrip.addView(filterRow,new android.widget.HorizontalScrollView.LayoutParams(-2,-2))" in model_page
assert "margin(modelFilterStrip,searchPanel,0,4);\n        modelRows=column();margin(modelRows,searchPanel,0,7)" in model_page
assert "modelFilterStrip.setFillViewport(true)" in model_page
assert "int maxChip=viewport>0?Math.min(dp(240),viewport):dp(240)" in main
assert "modelFilterStrip.addOnLayoutChangeListener" in model_page
assert "filter.getPaddingStart()+filter.getPaddingEnd()+dp(4),maxChip" in main
assert "refreshModelFilterLabels();\n        if(modelRows==null)return;" in main
assert "OnHandGlyphs.compactFilterSpinner(sourceFilter)" in model_page
assert "OnHandGlyphs.compactFilterSpinner(quantizationFilter)" in model_page
# F10A62: shared warm-neutral signature and quiet outline hierarchy.
assert "flatNavigationButton(menu)" in main and "flatNavigationButton(fresh)" in main
assert 'topPageTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL))' in main
assert 'greeting.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL))' in main
assert "refreshQuickActionPaint();" in main
quick=(src/"WorkbenchStyle.java").read_text().split("static void quickAction(",1)[1].split("static void navigationRow(",1)[0]
for required in ("composerShape(a,p.surface,p.border,1,24)","composerShape(a,p.surface,p.focus,2,24)",
    "composerShape(a,p.disabled,p.border,1,24)","colors(p.text,p.disabledText)","OnHandGlyphs.refresh(b)",
    "b.setSingleLine(false)","b.setEllipsize(null)"):
    assert required in quick,required
for forbidden in ("setOnClickListener(","setEnabled(","setText(","setSelected(","setVisibility("):
    assert forbidden not in quick,forbidden
assert colors["onhand_canvas_light"]=="#F9F8F5" and colors["onhand_canvas_dark"]=="#191A19"
assert colors["onhand_accent_light"]=="#79503E" and colors["onhand_accent_dark"]=="#E7C1AD"
# F10A62R1: distinguish the user-approved peach fill from accessible companion ink.
assert colors["onhand_primary_fill_light"]=="#E5BBA6" and colors["onhand_primary_fill_dark"]=="#D4A58E"
for mode in ("light","dark"):
    assert colors["onhand_primary_ink_"+mode]==("#6E3B28" if mode=="light" else "#5F3121")
    assert colors["onhand_bubble_ink_"+mode]==("#8A5039" if mode=="light" else "#F2C9B4")
    assert colors["onhand_bubble_muted_ink_"+mode]==("#895B47" if mode=="light" else "#E7B69B")
    assert colors["onhand_choice_fill_"+mode]==("#F4E3D9" if mode=="light" else "#4B3930")
    assert colors["onhand_choice_ink_"+mode]==("#79503E" if mode=="light" else "#F2C9B4")
    assert colors["onhand_choice_border_"+mode]==("#C9A48F" if mode=="light" else "#8C6A59")
    for token in ("primary_fill","primary_ink","bubble_ink","bubble_muted_ink","choice_fill","choice_ink","choice_border"):
        assert "0xff"+colors["onhand_"+token+"_"+mode][1:].lower() in policy
assert "this.primaryFill=primaryFill" in policy
assert "role==Role.PRIMARY?primaryFill" in policy and "status==ModelStatus.ACTIVE?choiceFill(true)" in policy
assert "return primaryAction?(enabled?primaryFill:disabled):surface" in policy
assert "positive?primary:muted" in policy
style_source=(src/"WorkbenchStyle.java").read_text()
primary_paint=style_source.split("static void primaryButtonPaint(",1)[1].split("static void composerSurface(",1)[0]
for required in ("p.primaryFill,p.primaryOutline(),1,radius","p.primaryFill,p.primaryText,2,radius",
    "colors(p.primaryText,p.disabledText)","b.setPaddingRelative(start,top,end,bottom)",
    "v.getBackground()==previous.background","R.id.onhand_primary_paint"):
    assert required in primary_paint,required
for forbidden in ("setOnClickListener(","setText(","setEnabled(","setVisibility("):
    assert forbidden not in primary_paint,forbidden
assert "WorkbenchStyle.primaryButtonPaint(this,b,14)" in main
assert "WorkbenchStyle.choiceButton(this,buttons[i],active[i])" in main
assert "WorkbenchStyle.refreshPrimaryButtonPaint(this,v)" in main
assert "primary?p.primaryOutline():p.border,primary?1:0,24" in style_source
assert "badgeSurface.setStroke(dp(1),p.choiceBorder(true))" in main
assert main.count("WorkbenchVisualPolicy.activeModel(item.installed,item.id,currentModel)")==2
assert "OnHandGlyphs.label(badge,OnHandGlyphs.Kind.CHECK,false)" in main
assert "WorkbenchStyle.choiceRows(this,options,checked)" in main
assert "getListView().setItemChecked(checked,true)" in main
assert "WorkbenchStyle.choiceRow(MainActivity.this,filterDisplay(getItem(pos)),pos==spinner.getSelectedItemPosition())" in main
assert "TextView caption=text(getString(label),10,MUTED,false)" in main
assert "row.setCheckMarkDrawable(mark)" in style_source
assert "row.setChecked(selected)" in style_source
assert "WorkbenchStyle.choiceRows(activity,labels,checked)" in (src/"OllamaFamilyPicker.java").read_text()
assert "WorkbenchStyle.choiceRows(activity,labels,checked)" in (src/"OllamaQuantPicker.java").read_text()
assert "WorkbenchStyle.choiceRows(a,labels,current)" in (src/"OnHandsLocale.java").read_text()
assert "WorkbenchStyle.spinnerChoices(pick,names)" in (src/"CloudChatPanel.java").read_text()
assert "p.choiceFill(true),p.choiceBorder(true),1" in style_source
assert "p.choiceFill(true),p.focus,2" in style_source
assert "p.choiceFill(false),p.choiceBorder(false),0" in style_source
assert "private void showComputeChoiceDialog(){showComputeChoiceDialog(computeChoiceControl);}" in main
assert "computeChoiceControl=compute;" in main
assert "if(control!=null)WorkbenchStyle.settingValue(control,getString(R.string.compute),computeChoiceLabel())" in main
assert "ACCENT=p.primary" in main
assert "active?bubbleInk():WHITE" in main
assert "user?bubbleInk():WHITE" in main
assert "selected?bubbleInk():WHITE" in main
assert "selected?WorkbenchVisualPolicy.palette(activeThemeDark).bubbleMutedInk():MUTED" in main
assert main.count("tileMutedColor(selected)")==2
assert "cell.setTextColor(WorkbenchStyle.palette(c).bubbleInk())" in (src/"ChatRichView.java").read_text()
assert "model_recommend_mark),11,bubbleInk(),true)" in main
assert "text.setTextColor(p.bubbleInk())" in (src/"CloudChatPanel.java").read_text()
assert "#B83B12" not in (res/"values/onhand_brand_theme.xml").read_text()
assert "#FFAD7B" not in (res/"values/onhand_brand_theme.xml").read_text()
# F10A63: local/cloud chat visual parity, compact single action and pixel-centered glyphs.
cloud_source=(src/"CloudChatPanel.java").read_text()
cloud_paint=cloud_source.split("void refreshBrandPaint()",1)[1].split("private int headerNaturalDp(",1)[0]
for required in ("WorkbenchStyle.navigationRow(owner,button)","WorkbenchStyle.quickAction(owner,latest)",
    "WorkbenchStyle.composerSurface(owner,composer,prompt.hasFocus())",
    "WorkbenchStyle.composerInput(owner,prompt)","WorkbenchStyle.composerAction(owner,send,true)",
    "WorkbenchStyle.composerAction(owner,stop,true)"):
    assert required in cloud_paint,required
for forbidden in ("setText(","setEnabled(","setVisibility(","setOnClickListener(","render("):
    assert forbidden not in cloud_paint,forbidden
for required in ("composerActions.addView(send,new LayoutParams(dp(48),dp(48)))",
    "composerActions.addView(stop,new LayoutParams(dp(48),dp(48)))",
    "cloudHeaderStacked(width,scale,headerNaturalDp(back,density),headerNaturalDp(settings,density))",
    "button.getPaint().measureText(button.getText().toString())","button.getCompoundPaddingStart()",
    "prompt.setOnFocusChangeListener((v,focused)->WorkbenchStyle.composerSurface(owner,composer,focused))",
    "send.setOnClickListener(v->prepareSend());stop.setOnClickListener(v->cancel())",
    "notice.setText(R.string.cloud_context_notice)"):
    assert required in cloud_source,required
assert "send.setLayoutParams(cs?new LayoutParams(0,-2,1f)" not in cloud_source
assert "if(cloudPanel!=null)cloudPanel.refreshBrandPaint()" in main
assert "if(latestButton!=null)WorkbenchStyle.quickAction(this,latestButton)" in main
glyph_src=(src/"OnHandGlyphs.java").read_text()
assert "WorkbenchLayoutPolicy.iconInsetPx(target,glyph,false)" in glyph_src
assert "WorkbenchLayoutPolicy.iconInsetPx(target,glyph,true)" in glyph_src
assert "v.setPaddingRelative(leading,leading,trailing,trailing)" in glyph_src
# F10A64: user-approved real-device home feedback.
assert main.index("rowItem(header,cloudShortcut,0,4)")<main.index("rowItem(header, fresh, 0, 0)")
assert "paintHeaderCloud(true)" in main
assert "OnHandGlyphs.label(cloudShortcut,OnHandGlyphs.Kind.CLOUD,!labeled)" in main
assert "WorkspaceLayoutPolicy.headerCloudLabelFits(header.getWidth()" in main
assert "topPageTitle.setOnClickListener(v->openHomeFromHeader())" in main
assert "topPageSubtitle.setOnClickListener(v->openHeaderModelPicker())" in main
assert "branding.setOnClickListener(" not in main
assert "header.setGravity(Gravity.TOP)" in main and "branding.setGravity(Gravity.TOP)" in main
assert "topPageTitle.setMinHeight(dp(WorkspaceLayoutPolicy.HEADER_TITLE_MIN_DP))" in main
assert "topPageSubtitle.setMinHeight(dp(WorkspaceLayoutPolicy.HEADER_MODEL_MIN_DP))" in main
assert "topPageSubtitle.setPadding(0,dp(WorkspaceLayoutPolicy.HEADER_MODEL_GAP_DP),0,0)" in main
assert "topPageTitle.setIncludeFontPadding(false)" in main and "topPageSubtitle.setIncludeFontPadding(false)" in main
assert "branding.addView(topPageTitle,lp(-1,-2))" in main and "branding.addView(topPageSubtitle,lp(-1,-2))" in main
assert "topPageTitle.setGravity(Gravity.BOTTOM|Gravity.START)" in main
assert "topPageSubtitle.setGravity(Gravity.TOP|Gravity.START)" in main
title_home=main.split("private void openHomeFromHeader()",1)[1].split("private void openHeaderModelPicker()",1)[0]
assert "if(isUiBusy())" in title_home and "if(cloudMode)returnToLocal()" in title_home
assert "historyReadable&&history.length()==0&&pendingLocalPrompt.isEmpty()" in title_home
assert "newChat();" in title_home and "openHeaderModelPicker(" not in title_home
assert "modelChooser" not in main and "LinearLayout modelRow = row()" not in main
assert "margin(starterPanel,localChatContent,0,0)" in main
assert main.index("margin(starterPanel,localChatContent,0,0)")<main.index("margin(composer, localChatContent, 4, 2)")
assert "margin(starterPanel,messages" not in main and "starterPanel=null" not in main
assert "ChatWorkspacePolicy.homeActionsVisible(activeTab==0&&!cloudMode" in main
assert "installParams=lp(-2,-2)" in main and "installParams.gravity=Gravity.CENTER_HORIZONTAL" in main
assert "WorkbenchStyle.primaryButtonPaint(this,install,8)" in main
picker=main.split("private void openHeaderModelPicker()",1)[1].split("private void selectModel(",1)[0]
for required in ("if(knownModels.isEmpty()){showTab(1);return;}",".setSingleChoiceItems(WorkbenchStyle.choiceRows(this,entries,checked),checked",
    "!knownModels.contains(entries[index])","selectModel(entries[index])","if(voice!=null)voice.cancel()"):
    assert required in picker,required
guide=main.split("private void showFirstRunGuide() {",1)[1].split("private void showHelp()",1)[0]
assert "R.string.onboarding_title" not in guide and "R.string.onboarding_body" not in guide
for required in ("ads.register(guideAd,AdSupport.PLACEMENT_ONBOARDING)","ads.showBanner(guideAd)","ads.detach(guideAd)"):
    assert required in guide,required
help_body=main.split("private void showHelp()",1)[1].split("private void startServer()",1)[0]
assert "R.string.onboarding_body" in help_body and "R.string.help_body" in help_body
assert "ads." not in help_body
# F10A65: explicit debug/license-test billing only; no default or production purchases.
billing=(src/"PlayBillingController.java").read_text()
billing_policy=(src/"BillingEntitlementPolicy.java").read_text()
billing_gradle=Path("app/build.gradle").read_text()
ad_source=(src/"AdSupport.java").read_text()
assert "com.android.billingclient:billing:8.3.0" in billing_gradle
assert "buildConfigField 'boolean', 'BILLING_TEST_ENABLED', 'false'" in billing_gradle
assert 'BillingEntitlementPolicy.enabled(BuildConfig.DEBUG,BuildConfig.BILLING_TEST_ENABLED,key)' in billing
assert 'onhand_remove_ads_lifetime' in billing_policy
for required in ("queryProductDetailsAsync","queryPurchasesAsync","enablePendingPurchases",
    "getFormattedPrice()","getOfferToken()","getRentalDetails()","getPreorderDetails()",
    "BillingEntitlementPolicy.verify(key,purchase.getOriginalJson(),purchase.getSignature())",
    "Purchase.PurchaseState.PURCHASED","Purchase.PurchaseState.PENDING","acknowledgePurchase(",
    "case OWNED:applyOwned(true)","case PENDING:applyOwned(false)","case INVALID:applyOwned(false)",
    "billing_restore","client.launchBillingFlow(owner,params)","BillingEntitlementPolicy.mayBuy(",
    "if(!canBuy())","clientSerial","if(!current(ticket))return","previous.endConnection()"):
    assert required in billing,required
for forbidden in ("consumeAsync","getSharedPreferences(","getOrderId()","Log.","HttpURLConnection"):
    assert forbidden not in billing,forbidden
assert billing.count("launchBillingFlow(")==1
assert "debug&&optIn" in billing_policy
assert "if(testAdFree)return false;" in ad_source
assert 'return BuildConfig.DEBUG && prefs.getBoolean("enabled", true)' in ad_source
assert "ads::setTestAdFree" in main and "billing.destroy()" in main
assert "ads.register(downloadAdSlot,AdSupport.PLACEMENT_DOWNLOAD)" in main
print("PASS: approved launcher SHA-256, both adaptive masks, light/dark dialog palettes and native UI wiring")

# F10A78: the model picker stays discoverable and long workflow context is blocked before attempt reservation.
assert "topPageSubtitle.setCompoundDrawablesRelative(null,null,local?OnHandGlyphs.drawable(this,OnHandGlyphs.Kind.CARET" in main
assert "if(!cloudMode)label+=\" ▾\";" not in main
workflow_source=(src/"LocalWorkflow.java").read_text()
assert workflow_source.index("if(!DocumentBatchPolicy.fits(stepPrompt,WorkflowPolicy.MAX_TOKENS))") < workflow_source.index("c.attempts++;c.totalAttempts++")
assert 'put("content",stepPrompt)' in workflow_source

# F10A79: exact-generation early GPU stream retry, bounded diagnostic readers, memory cache trim, and immutable-context resume guard.
assert "GpuRunner.stopFailedStream(getApplicationContext(),modelAtStart,streamGeneration,()->chatCancelled)" in main
assert "GpuRunner.streamGeneration(modelAtStart)" in main
assert "if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)searchCache.clear();" in main
assert "refreshHeaderAccess(); // repaint trailing model caret" in main
for engine in ("GpuRunner.java","DistributedRunner.java","OllamaForegroundService.java"):
    assert "GpuOffloadEvidence.readDiagnosticLine(" in (src/engine).read_text()
assert "WorkflowRunJournal.resumableReason(reason)&&budget(" in (src/"LocalWorkflow.java").read_text()

# F10A80: completed-stream-only cooldown reset and exact installed metadata.
gpu_source=(src/"GpuRunner.java").read_text()
assert gpu_source.count("retryBudget.succeeded(")==1
assert "finishSuccessfulStream(Context context" in gpu_source
assert "boolean retired=GpuRunner.stopFailedStream(" in main and "if(!retired)throw gpuError" in main
assert "GpuRunner.finishSuccessfulStream(getApplicationContext(),modelAtStart,streamGeneration" in main
assert "ModelTileCatalog.displayBytes(variantInstalled(v)" in main
assert "ModelTileCatalog.displayQuant(variantInstalled(v)" in main
assert "return !v.hf()&&knownModels.contains(v.model)" in main
assert "WorkflowPolicy.resumeChoiceEnabled(idle,current.resumable()" in (src/"AutomationUi.java").read_text()

# F10A81: preserve the last valid installed snapshot and recheck download consent.
assert "final long sequence=++installedModelRefreshSerial" in main
assert "ModelTileCatalog.acceptSnapshot(sequence,installedModelRefreshSerial" in main
assert "InstalledModelInventory.names(result)" in main
inventory_source=(src/"InstalledModelInventory.java").read_text()
assert "models==null||!ModelTileCatalog.validSnapshotCount(models.length())" in inventory_source
assert "beginDownload(model,featuredBytes)" in main
assert "ModelDownloadBudget.requiresReconfirmation(reviewedBytes,currentBytes)" in main
assert main.index("if(!hasDownloadStorage(Math.max(reviewedBytes,currentBytes)))return;") < main.index("pullBusy = true; pullCancelled = false;")
assert "BenchmarkRecommendation.adjustment(profile.recommendableCpuRate(),profile.recommendableGpuRate())" in main
assert "DocumentBatchPolicy.fits(WorkflowPolicy.firstPrompt(plan),WorkflowPolicy.MAX_TOKENS)" in workflow_source

# F10A82: require a successful pull protocol and exact installed tag before showing chat action.
assert "OllamaHttp.streamPull(connection, OllamaHttp.pullBody(model)" in main
assert "ModelTileCatalog.resolveInstalledTag(model,knownModels)" in main
assert "selectModel(installed);showTab(0)" in main
assert "NativeWeightPreflight.validGguf(copied,total)" in main
assert "ggufImportBusy||chatBusy" in main
hf_source=(src/"HuggingFaceCatalog.java").read_text()
assert "NativeWeightPreflight.validGguf(gguf,weight.size)" in hf_source
assert "ModelDownloadBudget.registrationRequiredBytes(weight.size)" in hf_source
assert "if(count>weight.size-downloaded)" in hf_source

# F10A83: completion readback and process-wide model transfer ownership.
assert "confirmedTag=OllamaHttp.confirmInstalledTag(model,()->pullCancelled)" in main
assert "OllamaHttp.confirmInstalledTag(modelName,()->ggufImportCancelled)" in main
assert "OllamaHttp.confirmInstalledTag(modelName,stopped::get)" in hf_source
assert main.count("transfer=ModelDownloadBudget.tryTransfer()")==2
assert "transfer=ModelDownloadBudget.tryTransfer()" in hf_source
assert "HuggingFaceCatalog.cancelFor(this)" in main
assert "serial!=pullSerial" in main
assert "||ModelDownloadBudget.transferBusy()" in main

# F10A84: consistent cloud preflight, completed response cross-check and common voice chunk ownership.
assert "CloudHistory.requestChars(messages)" in (src/"CloudApi.java").read_text()
assert "CloudHistory.requestChars(messages)" in (src/"CloudRequestAdvice.java").read_text()
assert "finalText.contentEquals(answer)" in (src/"CloudApi.java").read_text()
assert "playback.nextAudible()" in (src/"OnHandsVoice.java").read_text()
assert "totals.exactCost()" in (src/"CloudRequestAdvice.java").read_text()

# F10A85: strict local text-only transport and original-byte transaction comparison.
local_stream=(src/"LocalInferenceStream.java").read_text()
assert "if(requireTerminal&&choices.length()!=1)" in local_stream
assert "requireTextOnly(content)" in local_stream and "requireTextOnly(delta)" in local_stream
assert "LocalInferenceStream.strictUtf8(checkedStream(connection))" in (src/"OllamaHttp.java").read_text()
assert "LocalChatTurns.validFragment" in (src/"StructuredTextStream.java").read_text()
assert "Arrays.equals(bytes,original)" in (src/"ProjectTransactions.java").read_text()
assert "int scanLimit=Math.min(text.length(),4096)" in (src/"VoiceInteractionPolicy.java").read_text()

# F11-1A: presentation state is separate from persistent model/filter identifiers.
assert "SelectionPresentation.filterActive(i,values[i])" in main
assert "SelectionPresentation.filterValue(localized,active)" in main
assert "OnHandGlyphs.filterSelection(filter,active)" in main
assert "SelectionPresentation.filterValue(filterDisplay(getItem(pos)),active)" in main
assert "OnHandsLocale.currentLabel(this)" in main
assert "WorkbenchStyle.settingValue(workspaceModeButton" in main
assert "WorkbenchStyle.settingValue(control,getString(R.string.compute),computeChoiceLabel())" in main
assert "compact_filter_active" in (src/"OnHandGlyphs.java").read_text()
assert "SelectionPresentation.settingDescription(label,value)" in (src/"WorkbenchStyle.java").read_text()
print("PASS: F11-1A explicit filter selection and setting summaries")

# Keep setting summaries narrowly scoped; paint-only composer and navigation helpers still cannot change text.
setting_style=style_source.split("static void settingValue(",1)[1].split("static void field(",1)[0]
for required in ("SelectionPresentation.settingText(label,value)","RelativeSizeSpan(0.86f)","StyleSpan(Typeface.BOLD)",
    "button.setText(content)","button.setContentDescription(SelectionPresentation.settingDescription(label,value))",
    "button.setSingleLine(false)","button.setEllipsize(null)","dp(button.getContext(),60)"):
    assert required in setting_style,required
for forbidden in ("setOnClickListener(","setEnabled(","setVisibility(","setSelected(","getPreferences(","setFilters("):
    assert forbidden not in setting_style,forbidden
print("PASS: settings text ownership is separate from protected paint-only helpers")

# F11-1B: matching card actions and growing content, retaining all actual state/transfer guards.
for block in (grid,listing):
    assert "modelCardQuant(item)" in block and "modelCardSize(item)" in block
    assert "modelCardProvider(item)+benchmarkLabel(item.id)" in block
    assert "margin(modelCardActionHint(item,selected),card" in block
    assert "finishModelCardAccessibility(item,card)" in block
    assert "details.setSingleLine(false);details.setEllipsize(null)" in block
    assert "provenance.setSingleLine(false);provenance.setEllipsize(null)" in block
assert "ModelCardPresentation.Action action=modelCardAction(tile)" in main
assert "if(action==ModelCardPresentation.Action.OPEN_CHAT){selectModel(tile.id);showTab(0);return;}" in main
assert "case OPEN_CHAT:return getString(R.string.start_chat);" in main
assert "case CHOOSE_VARIANT:return getString(R.string.model_quant_select);" in main
assert "ModelCardPresentation.summary(modelCardQuant(item),modelCardSize(item),modelCardProvider(item),benchmarkLabel(item.id))" in status
assert "View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS" in status
assert "card.setTooltipText(item.id)" in status
assert main.count("setMinimumHeight(WorkspaceLayoutPolicy.modelCardHeightPx(sidePx,minCard))")==2
assert main.count("new LinearLayout.LayoutParams(sidePx,ViewGroup.LayoutParams.WRAP_CONTENT)")==2
assert "card.addView(name,new LinearLayout.LayoutParams(-1,0,1))" not in grid
for locale in ("values","values-ko","values-ja","values-b+zh+Hans","values-b+zh+Hant"):
    assert ET.parse(res/locale/"strings.xml").getroot().find("string[@name='model_card_access']").text=="%1$s · %2$s · %3$s · %4$s"
print("PASS: F11-1B action-aware and content-measured cards")

# F11-1C: opted-in popup ownership, safe width and unchanged choice identity.
popup=(src/"WorkbenchWindow.java").read_text()
for required in ("if(previous instanceof FitBinding)((FitBinding)previous).close()",
    "decor.setTag(R.id.onhand_workbench_fit,binding)", "ownerRoot.removeOnLayoutChangeListener(this)",
    "decor.removeCallbacks(resize)", "decor.removeOnAttachStateChangeListener(this)",
    "onViewDetachedFromWindow(View v){close();}", "WorkbenchDialogPresentation.usableWidth(",
    "WorkbenchDialogPresentation.combinedScale(", 'getString("font_size","normal")',
    "window.setLayout(target,window.getAttributes().height)"):
    assert required in popup,required
for forbidden in ("setOnDismissListener(", "setOnCancelListener(", "setFlags(", "clearFlags(", "dismiss()", "setContentView("):
    assert forbidden not in popup,forbidden
choice=style_source.split("private static CharSequence choiceLabel(",1)[1].split("static android.widget.ArrayAdapter<String> choiceRows(",1)[0]
for required in ("WorkbenchDialogPresentation.detailStart(label)", "new android.text.SpannableString(label)",
    "row.setText(choiceLabel(label))", "row.setChecked(selected)", "row.setSingleLine(false)"):
    assert required in choice,required
for forbidden in ("setOnClickListener(", "setOnItemSelectedListener(", "setSelection("):
    assert forbidden not in choice,forbidden
print("PASS: F11-1C popup sizing ownership and exact label styling")

# F11-1D: flow layout, stable child ownership, and shared workspace tool groups.
flow=(src/"AdaptiveAnswerActions.java").read_text()
for required in ("ActionFlowPolicy.rows(available,gap,single,widths)", "ActionFlowPolicy.fittedWidth(available,widths[i])",
    "WorkbenchDialogPresentation.combinedScale(", "child.layout(start,childTop,start+w,childTop+h)",
    "getLayoutDirection()==LAYOUT_DIRECTION_RTL", "child.getVisibility()==GONE"):
    assert required in flow,required
for forbidden in ("setOnClickListener(", "setEnabled(", "setVisibility(", "removeAllViews(", "setText("):
    assert forbidden not in flow,forbidden
batch=(src/"DocumentBatchUi.java").read_text()
assert "preview=button(inspectionActions,R.string.batch_preview" in batch
assert "inspect=button(inspectionActions,R.string.batch_inspect_excerpt" in batch
assert "copy=button(copyActions,R.string.batch_copy" in batch
assert "copyJson=button(copyActions,R.string.batch_copy_json" in batch
editor=(src/"AutomationUi.java").read_text()
assert editor.count("controls[0]=button(navigationActions,R.string.auto_editor_previous")==2
assert editor.count("controls[1]=button(navigationActions,R.string.auto_editor_next")==2
assert "controls[4]=button(orderActions,R.string.auto_move_up" in editor
assert "controls[5]=button(orderActions,R.string.auto_move_down" in editor
print("PASS: F11-1D shared action flow and workspace button groups")

# F11-1E: exact route identity, shared drawer focus treatment and viewport-bounded reading measure.
assert "WorkspaceChromePolicy.selectedDestination(activeTab,destination)" in main
assert "WorkspaceChromePolicy.selectionDescription(item.getText().toString(),active,getString(R.string.workspace_selected))" in main
assert "WorkspaceChromePolicy.centeredInsetPx(width,dp(workspaceReadingColumnDp((int)(width/density))),0)" in main
assert "WorkspaceChromePolicy.bubbleWidthPx(width,padding,dp(640),dp(80))" in main
assert "WorkspaceChromePolicy.centeredInsetPx(getWidth(),max,dp(6))" in (src/"CloudChatPanel.java").read_text()
print("PASS: F11-1E route-based drawer and bounded viewport")

# F11-2D: bounded read-only line preview retains the original exact comparison and guarded viewer.
project=(src/"ProjectWorkspaceUi.java").read_text()
comparison=project.split("private void compareVersions(",1)[1].split("private void version(",1)[0]
for required in ("ProjectVersionComparison.compare(old.text,current.text)", "ProjectLineDiff.compare(old.text,current.text)",
    "if(!changes.identical())showLineDiff(lines)", "if(diff.coarse)label(s(R.string.project_line_diff_coarse)",
    "if(preview.truncated)label(s(R.string.project_line_diff_truncated)", "code.setTypeface(android.graphics.Typeface.MONOSPACE)",
    "code.setTextIsSelectable(true)", "comparisonSpan(R.string.project_compare_previous",
    "comparisonSpan(R.string.project_compare_current", "comparisonCurrent(state,p,a,ordinal)"):
    assert required in comparison,required
for forbidden in ("save(st", "editArtifact(", "restoreArtifact(", "setPrimaryClip(", "setOnClickListener("):
    assert forbidden not in comparison,forbidden
print("PASS: F11-2D bounded read-only project diff preview")

# F11-2E: explicit, bounded artifact file export; keep all existing clipboard actions.
assert "private static final int EXPORT_ARTIFACT = 707;" in main
assert "if(code==EXPORT_ARTIFACT){finishArtifactExport(result,data);return;}" in main
artifact=main.split("private boolean canExportArtifact()",1)[1].split("@Override protected void onActivityResult(",1)[0]
for required in ("artifactExportPending==null&&!artifactExportWriting&&exportScope.isEmpty()",
    "Intent.ACTION_CREATE_DOCUMENT", "Intent.CATEGORY_OPENABLE", "picker.setType(payload.format.mime)",
    "artifactExportPending=payload", "artifactExportPending=null", '"content".equals(data.getData().getScheme())',
    'openOutputStream(destination,"wt")', "payload.writeTo(out)", "FLAG_SECURE", "artifactExportWriting=false"):
    assert required in artifact,required
for forbidden in ("takePersistableUriPermission(", "getPreferences(", "putString(", "ACTION_SEND", "Runtime.getRuntime("):
    assert forbidden not in artifact,forbidden
assert "ArtifactFileExport.prepare(format,content.get())" in rich
assert "ArtifactFileExport.Format.CODE,()->b.body" in rich
assert "ArtifactFileExport.Format.MARKDOWN,()->b.raw" in rich
assert "ArtifactFileExport.csvFromSafeTsv(ChatBlocks.spreadsheetTsv(b))" in rich
chart_view=(src/"ChartArtifactView.java").read_text()
assert "ArtifactFileExport.Format.CHART_CSV,chart::csv" in chart_view
assert "ArtifactFileExport.Format.CHART_HTML,chart::html" in chart_view
print("PASS: F11-2E explicit artifact storage picker and immutable payload")

# F11-2F: explicit terminal report and immutable project version exports; single-revision report creation.
batch_ui=(src/"DocumentBatchUi.java").read_text()
project_ui=(src/"ProjectWorkspaceUi.java").read_text()
project_store=(src/"ProjectLibrary.java").read_text()
assert "ArtifactFileExport.Format.REPORT_JSON:ArtifactFileExport.Format.REPORT_TEXT" in batch_ui
assert "result==reviewed&&analyzed==plan&&eligible.getAsBoolean()" in batch_ui
assert "ArtifactFileExport.Format.PROJECT_TEXT,v.text" in project_ui
assert "snapshot==reviewed&&report==null&&!WORK.busy()" in project_ui
assert "reviewed.createProject(st,pid,projectName,aid,artifactName" in project_ui
assert "createProjectWithArtifact" in project_store
assert "projectModal?ProjectWorkspaceUi.workBusy():ProjectWorkspaceUi.busy()" in main
assert "artifactExportReview!=d||!canExportArtifact(projectModal,guard)" in main
assert "workspace?R.string.workspace_file_export_notice" in main
print("PASS: F11-2F reviewed report/version file exports and atomic project creation")

# r024: preserve the production wiring of the independently tested review boundaries.
code_review=(src/"CodeArtifactReviewUi.java").read_text()
for required in ("CodeArtifactReviewUi.open((MainActivity)c,v,language,original)",
                 "reviewCodeButton(c,b.language,b.body,scale)"):
    assert required in rich,required
assert main.count("CodeArtifactReviewUi.pause(this);")==1
assert main.count("CodeArtifactReviewUi.cancel(this);")==1
assert "ui.post(()->CodeArtifactReviewUi.resume(this))" in main
for required in ("!anchor.isShown()||!anchor.isEnabled()", "anchor.isAttachedToWindow()&&anchor.isShown()",
                 "v.isAttachedToWindow()&&v.isShown()&&v.isEnabled()", "session.edited(editor.getText().toString())",
                 "session.complete(request,result,editor.getText().toString())", "session.export(editor.getText().toString())",
                 "owner.requestCodeArtifactExport(payload,exportRequest)", "FLAG_SECURE", "IME_FLAG_NO_PERSONALIZED_LEARNING"):
    assert required in code_review,required
for required in ("b.isShown()&&b.hasWindowFocus()", "!reward.blocked()&&confirmation==null",
                 "header.setEnabled(available&&idle&&eligible.getAsBoolean())",
                 "if(uncertainSave!=null)sessionActions.setExpanded(true)",
                 "reportActions.update(result!=null||resumeProgressReport!=null,idle)",
                 "dialogueActions.update(followSession!=null&&followSession.count()>0,idle)",
                 "focused.clearFocus();header.requestFocus()"):
    assert required in batch,required
assert batch.count("=new ActionSection(panel,")==3
measure=(src/"ModelBenchmark.java").read_text().split("private Sample measure(",1)[1].split("private EngineResult measureEngine(",1)[0]
assert "BenchmarkSampleProtocol.read(" in measure and "LocalInferenceStream.strictUtf8(conn.getInputStream())" in measure
assert "optLong(" not in measure and "optDouble(" not in measure and "optString(" not in measure
branch=(src/"BranchWorkflowRun.java").read_text()
assert "resultGate.accepts(value)" in branch and "resultGate.requirePromptBudget(prompt,usePrevious)" in branch
for fixture in ("CodeArtifactReviewTest", "WorkflowResultGateTest", "BenchmarkSampleProtocolTest"):
    assert (Path("tests")/(fixture+".java")).is_file()
    assert "com.ollamapocket.app."+fixture in Path(".github/workflows/java-compile.yml").read_text()
print("PASS: r024 code review, typed result, disclosure recovery and strict benchmark production wiring")

# r025: voice readiness metadata and language/lifecycle boundaries.
# Optional addition to root-owned source/locale contract; src and res are existing roots.
voice_readiness_policy=(src/"VoiceReadinessPolicy.java").read_text()
voice_readiness_host=(src/"OnHandsVoice.java").read_text()
voice_readiness_ui=(src/"WorkspaceReadAloud.java").read_text()
assert "CHECK_MILLIS=15_000L" in voice_readiness_policy
assert "VoiceOfflinePolicy.eligible(name,rank,networkRequired,features)" in voice_readiness_policy
assert "VoiceInteractionPolicy.localeRank(target,locale)" in voice_readiness_policy
assert "readiness.publish(ticket,value,android.os.SystemClock.elapsedRealtime())" in voice_readiness_host
assert "if(closed||interrupted||!readinessChecking||!readiness.owns(ticket))return;" in voice_readiness_host
assert "READINESS_BUSY.compareAndSet(false,true)" in voice_readiness_host
assert "readiness.fail(readinessTicket,reason);cancel(true);toast(notice);" in voice_readiness_host
assert "VoiceReadinessPolicy.Session state=speech.readinessState();" in voice_readiness_ui
assert "VoiceReadinessPolicy.Failure problem=speech.playbackFailure();" in voice_readiness_ui
assert "if(!bound())return;" in voice_readiness_ui
assert "if(actionable(v)){dispose();VoiceModelsUi.show(owner);}" in voice_readiness_ui
voice_readiness_keys=set(re.findall(r"R\.string\.(voice_readiness_[a-z_]+)",voice_readiness_ui))
assert len(voice_readiness_keys)==22
for locale in ("values","values-ko","values-ja","values-b+zh+Hans","values-b+zh+Hant"):
    voice_readiness_strings=ET.parse(res/locale/"strings.xml").getroot().findall("string")
    voice_readiness_names=[e.get("name") for e in voice_readiness_strings if e.get("name","").startswith("voice_readiness_")]
    assert set(voice_readiness_names)==voice_readiness_keys and len(voice_readiness_names)==22,locale

print("PASS: r025 voice readiness production wiring and five-locale parity")

# r025: the host policies must remain connected to the reviewed production paths.
context_preview=(src/"LocalContextPreview.java").read_text()
assert "LocalChatTurns.validPrompt(rawDraft)" in context_preview
assert "LocalChatTurns.request(source,prompt)" in context_preview
assert "LocalContextPreview.prepare(localMessages(history),draft)" in main
assert "this::showLocalContextPreview" in main
assert "if(deepMode)" in main.split("private void showLocalContextPreview()",1)[1].split("private static String shortTitle",1)[0]
assert "copy.restore()" in code_review and "RECOVERY.take(ticket,ownerToken,contextToken,now())" in code_review
assert "if(code!=null&&!code.selected())" in main
assert "if(code!=null&&!code.mayWrite())" in main
assert "if(code!=null)code.written(state==R.string.artifact_file_export_done)" in main
automation_form=(src/"AutomationUi.java").read_text()
assert "form=new WorkflowResultForm(raw)" in automation_form
assert "form.encode()" in automation_form and "if(editor.unchanged()){d.dismiss();return;}" in automation_form
cloud_panel=(src/"CloudChatPanel.java").read_text()
assert "requestLifecycle.prepare(ledgerScope,ir,or)" in cloud_panel
assert "if(!requestLifecycle.dispatch(attempt))return;" in cloud_panel
assert "requestLifecycle.acceptsPartial(attempt)" in cloud_panel
assert "requestLifecycle.finish(attempt" in cloud_panel and "requestLifecycle.cancel()" in cloud_panel
strict_profile=(src/"BenchmarkProfile.java").read_text()
assert "ToolJsonPolicy.requireEngineObject(raw,8192)" in strict_profile
assert "if(!(value instanceof Integer)&&!(value instanceof Long))" in strict_profile
for fixture in ("CodeExportRecoveryTest","WorkflowResultFormTest","VoiceReadinessPolicyTest",
                "CloudRequestLifecycleTest","LocalContextPreviewTest","BenchmarkRoutingIntegrationTest"):
    assert (Path("tests")/(fixture+".java")).is_file()
    assert "com.ollamapocket.app."+fixture in Path(".github/workflows/java-compile.yml").read_text()
print("PASS: r025 exact context, fresh export recovery, scalar form, one-shot dispatch and strict profile wiring")

# r025: explicit current-context cloud failure recovery.
# Optional addition to root-owned source/locale contract; src, res, re, ET are existing names.
cloud_failure_policy=(src/"CloudFailureAdvice.java").read_text()
cloud_failure_ui=(src/"CloudChatPanel.java").read_text()
assert "ticket.provider==provider&&ticket.model.equals(model)&&ticket.request==request" in cloud_failure_policy
assert "history.isCurrent(scope,model,ticket.session,ticket.revision)" in cloud_failure_policy
assert "active=null;\n            if(action(ticket.cause)" in cloud_failure_policy
assert all(token not in cloud_failure_policy for token in ("getMessage(","getLocalizedMessage(","getCause("))
assert "troubleshoot.setVisibility(GONE);" in cloud_failure_ui
assert "cause=CloudFailureAdvice.classify(e);" in cloud_failure_ui
assert "failureAdvice.available(ticket,provider,model,history,scope(provider),serial,failureAdviceReady())" in cloud_failure_ui
assert "!failureDialog.getWindow().getDecorView().hasWindowFocus()" in cloud_failure_ui
assert "failureDialog=dialog;showAction(dialog);" in cloud_failure_ui
assert "()->{clearFailureAdvice();configure();},()->{clearFailureAdvice();prepareSend();}" in cloud_failure_ui
cloud_failure_keys=set(re.findall(r"R\.string\.(cloud_failure_[a-z_]+)",cloud_failure_ui))
assert len(cloud_failure_keys)==11
for locale in ("values","values-ko","values-ja","values-b+zh+Hans","values-b+zh+Hant"):
    cloud_failure_strings=ET.parse(res/locale/"strings.xml").getroot().findall("string")
    cloud_failure_names=[e.get("name") for e in cloud_failure_strings if e.get("name","").startswith("cloud_failure_")]
    assert set(cloud_failure_names)==cloud_failure_keys and len(cloud_failure_names)==11,locale

print("PASS: r025 cloud failure guidance preserves explicit full request review")

# r025: exact report excerpt navigation and preserved parent reading state.
evidence_policy=(src/"DocumentEvidenceReview.java").read_text()
evidence_ui=(src/"DocumentBatchUi.java").read_text()
evidence_viewer=(src/"WorkspaceTextViewer.java").read_text()
for required in ("report.plan==now.plan&&report.result==now.result", "Arrays.equals(this.revision,revision)",
                 "report.lookup(entry.id)!=note", "report.hasExtractedEvidence(note)",
                 "unit.end-unit.start>DocumentBatchPolicy.UNIT_CHARS", "report.extracted(note)",
                 "original.equals(unit.text)"):
    assert required in evidence_policy,required
for required in ("viewReport=viewer.addRelated", "R.string.batch_evidence_select,this::evidenceReview",
                 "this::reportReadable", "dialog==screen&&reportReadable()",
                 "new DocumentEvidenceReview(screen,snapshot(),savedSessionId,savedSessionRevision)",
                 "evidence.read(entry,screen,snapshot(),savedSessionId,savedSessionRevision)",
                 "excerpt.setText(value.excerpt);generated.setText(value.generated)"):
    assert required in evidence_ui,required
report_read_guard=evidence_ui.split("private boolean reportReadable(){",1)[1].split("\n    }",1)[0]
assert "visible()&&!busy()&&result!=null&&analyzed!=null&&confirmation==null&&eligible.getAsBoolean()" in report_read_guard
evidence_binding=evidence_ui.split("private WorkspaceTextViewer.RelatedReview evidenceReview(){",1)[1].split("public WorkspaceTextViewer.Child create",1)[0]
for forbidden in ("reward.blocked()", "startAuthorized", "deepEligible", "workspaceReward"):
    assert forbidden not in report_read_guard and forbidden not in evidence_binding,forbidden
print("PASS: report/evidence read guard parity; execution entitlement expiry does not revoke reads")
for required in ("related=relatedFactory.get()", "relatedChild=child;confirmation=d",
                 "related.create(this::alive)", "current==reading&&lastMatch==match&&lastQuery.equals(search)",
                 "scroll.scrollTo(x,y)", "if(related!=null)related.close()"):
    assert required in evidence_viewer,required
print("PASS: exact report evidence binding and parent-owned read-only child wiring")

# r025: same-source Auto evidence and actual Activity setting identity.
# Fragment for root's source-contract script, after src and main are initialized.
# These are wiring checks, not an Android lifecycle or hardware test.
reason_profile=(src/"BenchmarkProfile.java").read_text()
assert "String preferredLocalMode(){return preference().route;}" in reason_profile
assert "return measuredDecision(raw,model,runtime,liveDigest,now).route;" in reason_profile
assert reason_profile.count("gpu.decode>cpu.decode*1.10")==1
assert reason_profile.count("gpu.ttft<=cpu.ttft*1.5+500")==1
assert "ToolJsonPolicy.requireEngineObject(raw,8192)" in reason_profile
assert "if(!(value instanceof Integer)&&!(value instanceof Long))" in reason_profile
reason_benchmark=(src/"ModelBenchmark.java").read_text()
assert "return measuredAutoDecision(context,model).route;" in reason_benchmark
reason_window=reason_benchmark.split("private static final class AutoReasonReview",1)[1].split("private static BenchmarkProfile.Measurement measurement",1)[0]
reason_worker=reason_window.split("worker=new Thread(()->",1)[1]
assert "owner.getPreferences(Context.MODE_PRIVATE)" in reason_worker
assert "getPreferences(" not in reason_window.split("worker=new Thread(()->",1)[0]
assert "preferences.registerOnSharedPreferenceChangeListener(changed)" in reason_worker
assert "preferences.unregisterOnSharedPreferenceChangeListener(changed)" in reason_window
assert "autoReasonReview!=this" in reason_worker and "!eligible.getAsBoolean()" in reason_worker
assert ".putString(" not in reason_window and "GpuRunner.ensure" not in reason_window
assert 'getSharedPreferences("MainActivity"' not in reason_benchmark
reason_run=reason_benchmark.split("private Report run(",1)[1].split("public static void showSaved",1)[0]
assert "String selected,Progress progress" in reason_run
assert 'if(compare) modes.addAll(Arrays.asList("cpu","gpu","cooperative"));' in reason_run
assert "getPreferences(" not in reason_run and "getSharedPreferences(" not in reason_run
reason_show_worker=reason_benchmark.split("Thread t=new Thread(()->",1)[1]
assert 'activity.getPreferences(Context.MODE_PRIVATE).getString("compute_preference","auto")' in reason_show_worker
assert "bench.run(activity.getApplicationContext(),model,which==0,selected," in reason_show_worker
assert "ModelBenchmark.showAutoReason(this,reviewedModel,reviewedMode" in main
assert "ModelBenchmark.cancelAutoReason(this);" in main.split("@Override protected void onPause()",1)[1].split("super.onPause();",1)[0]
assert "ModelBenchmark.cancelAutoReason(this);" in main.split("@Override protected void onDestroy()",1)[1].split("super.onDestroy();",1)[0]

print("PASS: r025 same-source Auto explanation, worker metadata and Activity settings")
