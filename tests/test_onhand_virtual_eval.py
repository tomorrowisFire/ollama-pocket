import copy
import hashlib
import tempfile
import unittest
from pathlib import Path
import onhand_virtual_eval as q

class InstallReceiptTest(unittest.TestCase):
    def test_exact_and_push_banner(self):
        for data in ("Success\n", "Performing Push Install\r\nSuccess\r\n"):
            self.assertEqual(q.install_receipt(0, data, "")["status"], "PASS")
    def test_no_banner_spoof(self):
        for data in ("Success\nPerforming Push Install", "XSuccess", "Error\nSuccess", "Success\nSuccess"):
            self.assertEqual(q.install_receipt(0, data, "")["status"], "BLOCKED")
    def test_exit_status_and_safe_diagnostic(self):
        self.assertEqual(q.install_receipt(1, "Success", "")["status"], "BLOCKED")
        self.assertEqual(q.install_receipt(0, "Success", "error")["status"], "BLOCKED")
        r=q.install_receipt(1, "", "adb failed [INSTALL_FAILED_NO_MATCHING_ABIS] /path/hidden")
        self.assertEqual(r["failure_code"], "INSTALL_FAILED_NO_MATCHING_ABIS")
        self.assertNotIn("hidden",repr(r))

class GateTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name)
        p=self.root/"fixture.txt"
        p.write_text("SYNTHETIC GATE FIXTURE; not runtime evidence",encoding="utf-8")
        self.ev=[{"path":p.name,"sha256":hashlib.sha256(p.read_bytes()).hexdigest()}]
        self.identity={"commit":"a"*40,"apk_sha256":"b"*64}
        self.data={"schema":1,**self.identity,"smoke":{**self.identity,"status":"PASS","environment":"ANDROID_EMULATOR","evidence":self.ev},"reviews":{},"defect_register":{}}
        for rid,domain in q.DOMAINS.items():
            self.data["reviews"][rid]={**self.identity,"domain":domain,"status":"REVIEWED","mode":"INDEPENDENT_AGENT","environment":"ANDROID_EMULATOR","coverage":"COMPLETE","session_id":"fixture-"+rid,"scores":dict(q.RUBRIC),"evidence":self.ev,"defects":[]}
    def result(self):
        return q.gate(self.data,self.root)
    def test_synthetic_valid(self):
        self.assertEqual(self.result()["status"],"READY_FOR_VIRTUAL_REVIEW")
    def test_missing_smoke(self):
        self.data["smoke"]["status"]="PREFLIGHT_ONLY"
        self.assertEqual(self.result()["status"],"BLOCKED")
    def test_wrong_sha(self):
        self.data["reviews"]["J"]["apk_sha256"]="c"*64
        self.assertIsNone(self.result()["mean"])
    def test_duplicate_session(self):
        self.data["reviews"]["J"]["session_id"]="fixture-A"
        self.assertIsNone(self.result()["mean"])
    def test_mock_review(self):
        self.data["reviews"]["A"]["mode"]="SIMULATED"
        self.assertIsNone(self.result()["mean"])
    def test_missing_score(self):
        self.data["reviews"]["F"]["scores"]["performance"]=None
        self.assertIsNone(self.result()["mean"])
    def test_mean_92(self):
        for row in self.data["reviews"].values():
            row["scores"]["task"]=21
        self.assertEqual(self.result()["mean"],91)
        self.assertEqual(self.result()["status"],"BLOCKED")
    def test_minimum_90(self):
        self.data["reviews"]["A"]["scores"]["task"]=19
        self.assertGreaterEqual(self.result()["mean"],92)
        self.assertEqual(self.result()["status"],"BLOCKED")
    def test_repeated_p3_overrides_score(self):
        for rid in "AB":
            self.data["reviews"][rid]["defects"]=[{"id":"shared-defect","severity":"P3","evidence":self.ev}]
        self.assertEqual(self.result()["mean"],100)
        self.assertEqual(self.result()["status"],"BLOCKED")
        self.data["defect_register"]["shared-defect"]={**self.identity,"severity":"P3","status":"RESOLVED","retest":"PASS","evidence":self.ev}
        self.assertEqual(self.result()["status"],"READY_FOR_VIRTUAL_REVIEW")
    def test_single_critical(self):
        self.data["reviews"]["C"]["defects"]=[{"id":"critical","severity":"P1","evidence":self.ev}]
        self.assertEqual(self.result()["status"],"BLOCKED")
    def test_evidence_changed(self):
        (self.root/"fixture.txt").write_text("changed")
        self.assertEqual(self.result()["status"],"BLOCKED")
    def test_path_escape(self):
        self.data["smoke"]["evidence"]=[{"path":"../fixture.txt","sha256":"c"*64}]
        self.assertEqual(self.result()["status"],"BLOCKED")

if __name__=="__main__":
    unittest.main()
