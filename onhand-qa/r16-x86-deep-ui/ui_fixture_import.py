"""App-owned offline long context fixture import, pinned on both sides."""
import time
import onhand_qa_session as qa
import onhand_virtual_eval as q

from run_pair import SER,shell
from forward_adapter import Hold,must,SAFE_TAG

def fixture(path,expected_sha):
    must(path.is_file() and path.name=="OnHandControl.gguf" and 0<path.stat().st_size<=125_000_000
         and q.sha256(path)==expected_sha,"FIXTURE_FILE")
    # Preserve the setup proven in r08, with no positive chat or workflow after import.
    def seen(pred,code):
        nodes,_=qa.wait_ui(SER,pred,tries=10)
        must(nodes is not None,code)
        return nodes
    n=seen(lambda z:qa.own_text(z,"Test advertisement") or qa.only_control(z,"Open chat history and menu"),
           "STARTUP")
    qa.close_known_startup_dialog(SER,n)
    tags,_=qa.local_inventory(SER)
    must(not tags,"INITIAL_MODEL_PRESENT")
    if tags is None:
        start=qa.settings_engine_seed(SER)
        must(start.get("status")=="PASS","OWNED_START")
    for _ in range(10):
        tags,_=qa.local_inventory(SER)
        if tags==set() and qa.model_diag(SER).get("app_ollama_service_present") is True:
            break
        must(not tags,"INITIAL_MODEL_PRESENT")
        time.sleep(2)
    else:
        raise Hold("OWNED_INVENTORY")
    remote="/sdcard/Download/"+path.name
    q.adb("-s",SER,"push",str(path),remote,timeout=90)
    must(shell("sha256sum",remote,timeout=60).split()[:1]==[expected_sha],"FIXTURE_GUEST_HASH")
    n=seen(lambda z:qa.only_control(z,"Open chat history and menu"),"CHAT_MENU")
    qa.tap(SER,qa.only_control(n,"Open chat history and menu"))
    n=seen(lambda z:qa.only_control(z,"Models"),"MODEL_MENU")
    qa.tap(SER,qa.only_control(n,"Models"))
    seen(lambda z:qa.own_text(z,"Models"),"MODEL_PAGE")
    imp=qa.import_control(SER)
    must(imp is not None,"MODEL_IMPORT_CONTROL")
    qa.tap(SER,imp)
    ok,_=qa.local_picker_file(SER,"OnHandControl.gguf")
    must(ok,"MODEL_PICKER")
    for _ in range(45):
        tags,_=qa.local_inventory(SER)
        if tags:
            must(len(tags)==1,"MODEL_SET")
            tag=next(iter(tags))
            must(SAFE_TAG.fullmatch(tag),"MODEL_NAME")
            return tag
        time.sleep(2)
    raise Hold("MODEL_NOT_IMPORTED")

