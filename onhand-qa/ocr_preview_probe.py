"""Bounded real offline OCR QA; requires exact signed product + actual local model header.
Only supplied synthetic PNG/PDF fixtures. No export, no file or app-state edits outside this disposable guest.
"""
import re, subprocess, time, xml.etree.ElementTree as ET
from pathlib import Path
import onhand_virtual_eval as q

FIXTURES = (
  ("image_pdf_page2","OnHand-QA-ocr-two-pages.pdf","1e13e4d9945eba93d9ac60e71217a9540b59793dd9f875d1a67fb17ef4986348"),
)
EXPECTED="RIVET COUNT 57"
OMITTED="RIVET COUNT 17"
OCR_PICK="Choose PNG, JPEG, WEBP or a PDF page"
OCR_MENU="Image / scanned PDF OCR"
PAGE_NOTE="OCR of PDF page 2 of 2. Other pages are not included."
TARGET_MODEL="onhand-synthetic-stories:latest"

def require(value,reason):
    if not value:raise ValueError(reason)

def verify_ocr(serial,home,fixtures,qa,verify):
    verify(serial)
    require(serial=="emulator-5554","unexpected emulator")
    result={"status":"PARTIAL","cases":{},"scope":"Only synthetic actual Android OCR previews; not inferred answers or permission outside offline QA"}
    def seen(pred,tries=8):return qa.wait_ui(serial,pred,tries=tries)[0]
    def exact_point(nodes,label):
        direct=qa.only_control(nodes,label)
        if direct is not None:return direct
        owned=[n for n in nodes if n.get("package")==q.PACKAGE]
        candidates=[n for n in owned if n.get("enabled")=="true" and label.casefold() in
                    (n.get("text","").casefold(),n.get("content-desc","").casefold())]
        if len(candidates)!=1:return None
        exact=candidates[0]
        own=qa.rect_of(exact)
        if own and exact.get("clickable")=="true":return ((own[0]+own[2])//2,(own[1]+own[3])//2)
        parent={child:node for node in owned for child in node if child.tag=="node"}
        container=parent.get(exact)
        for _ in range(3):
            if container is None:return None
            if container.get("clickable")=="true" and container.get("enabled")=="true":
                a=qa.rect_of(exact);b=qa.rect_of(container)
                if a and b and b[0]<=a[0]<a[2]<=b[2] and b[1]<=a[1]<a[3]<=b[3]:
                    return ((a[0]+a[2])//2,(a[1]+a[3])//2)
            container=parent.get(container)
        return None
    def control(nodes,label):
        point=exact_point(nodes,label)
        require(point is not None,"missing exact control")
        qa.tap(serial,point)
    for kind,name,digest in FIXTURES:
        result["cases"][kind]={"status":"NOT_RUN"}
        if home is None:continue
        stage="verify_input"
        try:
            f=Path(fixtures)/name
            require(f.is_file() and f.stat().st_size<=100_000 and q.sha256(f)==digest,"fixture mismatch")
            require(qa.own_text(home,TARGET_MODEL) and qa.composer(home) is not None,"model-bound Home not verified")
            remote="/sdcard/Download/"+name
            q.adb("-s",serial,"push",str(f),remote)
            check=q.adb("-s",serial,"shell","sha256sum",remote).split()
            require(check and check[0]==digest,"guest input mismatch")
            stage="attach_control"
            control(home,"Attach file")
            stage="ocr_menu_row"
            def menu_choice(nodes):return qa.android_picker_choice(nodes,"Attach file",OCR_MENU)
            menu=seen(lambda nodes:menu_choice(nodes)[0] is not None)
            require(menu is not None,"ocr_menu_not_selectable")
            point,kind_choice=menu_choice(menu)
            result["cases"][kind]["ocr_menu_row"]=kind_choice
            qa.tap(serial,point)
            stage="ocr_config_pick_control"
            dialog=seen(lambda nodes:exact_point(nodes,OCR_PICK) is not None)
            require(dialog is not None,"ocr_config_pick_not_selectable")
            stage="actual_ocr_page"
            if kind=="image_pdf_page2":
                candidates=[n for n in dialog if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText" and n.get("text")=="1" and n.get("enabled")=="true"]
                require(len(candidates)==1 and qa.rect_of(candidates[0]),"exact page field missing")
                a,b,c,d=qa.rect_of(candidates[0])
                qa.tap(serial,((a+c)//2,(b+d)//2))
                q.adb("-s",serial,"shell","input","keyevent","KEYCODE_MOVE_END","KEYCODE_DEL")
                q.adb("-s",serial,"shell","input","text","2")
                dialog=seen(lambda ns:exact_point(ns,OCR_PICK) is not None and
                    sum(n.get("package")==q.PACKAGE and n.get("class")=="android.widget.EditText" and n.get("text")=="2" for n in ns)==1)
                require(dialog is not None,"actual page two was not set")
            control(dialog,OCR_PICK)
            selected,why=qa.local_picker_file(serial,name)
            require(selected,"system OCR picker witness missing")
            stage="actual_recognized_text"
            def parse_preview(nodes):
                own=[n for n in nodes if n.get("package")==q.PACKAGE]
                notes=[]
                bodies=[]
                for n in own:
                    label=" ".join(n.get("text","").split())
                    if label.startswith("OCR of PDF page "):notes.append(label)
                    if n.get("class")=="android.widget.EditText" and label:bodies.append(label.upper())
                return {"known_full_excerpt_count":len(bodies),
                        "only_requested_marker":len(bodies)==1 and EXPECTED in bodies[0] and OMITTED not in bodies[0],
                        "opposite_marker":any(OMITTED in b for b in bodies),
                        "page2_note":PAGE_NOTE in notes,
                        "page1_note":any(n.startswith("OCR of PDF page 1 ") for n in notes)}
            preview=seen(lambda ns:qa.own_text(ns,"Preview extracted text"),tries=16)
            require(preview is not None,"exact own preview never appeared")
            stage="actual_page2_dialog_scroll_readback"
            all_facts={}
            for i in range(7):
                require(qa.own_text(preview,"Preview extracted text"),"expected secure own dialog lost")
                observed=parse_preview(preview)
                for key,value in observed.items():
                    all_facts[key]=max(all_facts.get(key,0),value) if type(value)==int else all_facts.get(key,False) or value
                if all_facts.get("page2_note") and all_facts.get("only_requested_marker"):break
                if all_facts.get("page1_note") or all_facts.get("opposite_marker"):break
                views=[qa.rect_of(n) for n in preview if n.get("package")==q.PACKAGE and n.get("class")=="android.widget.ScrollView" and n.get("scrollable")=="true"]
                bounds=[b for b in views if b and b[3]-b[1]>=100]
                if len(bounds)!=1:break
                x1,y1,x2,y2=bounds[0];x=(x1+x2)//2;h=y2-y1
                q.adb("-s",serial,"shell","input","swipe",str(x),str(y1+h*4//5),str(x),str(y1+h//3),"350")
                time.sleep(.3)
                preview=qa.ui_nodes(serial)
            result["cases"][kind]["page_facts_only"]=all_facts
            require(all_facts.get("page2_note") and all_facts.get("only_requested_marker")
                    and not all_facts.get("opposite_marker") and not all_facts.get("page1_note"),
                    "exact page note/sole extracted body/omission not confirmed")
            stage="reopen_original_chat"
            control(preview,"Cancel")
            home=seen(lambda ns:qa.composer(ns) is not None and qa.own_text(ns,TARGET_MODEL))
            require(home is not None,"original normal chat not restored")
            result["cases"][kind]={"status":"PASS","fixture_sha256":digest,
                "matched_synthetic_text":True,"omitted_unselected_page":True,"original_chat_unchanged":True,"page_facts_only":all_facts}
        except (ValueError,OSError,IndexError,subprocess.SubprocessError,ET.ParseError) as e:
            result["cases"][kind].update(status="BLOCKED",failure_stage=stage,reason=type(e).__name__)
            try:
                ns=qa.ui_nodes(serial)
                labels=[n.get("text","").casefold() for n in ns if n.get("package")==q.PACKAGE]
                check={"attach_title":"Attach file","text_range":"Text / Office / PDF text","ocr_item":OCR_MENU,
                       "ocr_pick":OCR_PICK,"ocr_preview":"Preview extracted text","ocr_denied":"OCR could not complete.",
                       "model_needed":"Install a model from the Models page first."}
                result["cases"][kind]["bounds_only"]={k:any(v.casefold() in t for t in labels) for k,v in check.items()}
                if stage=="ocr_menu_row":
                    result["cases"][kind]["native_choice_status"]=qa.android_picker_choice(ns,"Attach file",OCR_MENU)[1]
            except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError):
                pass
            home=None
    if all(x["status"]=="PASS" for x in result["cases"].values()):result["status"]="PASS"
    return result,home
