"""Host regression of the exact live Android view method using inert typed view doubles."""
import pathlib,re,shutil,subprocess,sys,tempfile
root=pathlib.Path(__file__).resolve().parent
SOURCE_LIMIT=256_000
METHOD_MARKER="    // EXACT_METHOD_SLOT\n"
EXTRACT=re.compile(r"(?ms)^    private void restorePreviousReport\(int terminalStatus\)\{\n.*?^    \}\n(?=    private int stopLabel\()")
def check(path):
    assert path.is_file() and not path.is_symlink() and 1024<path.stat().st_size<SOURCE_LIMIT
    source=path.read_text(encoding="utf-8")
    assert source.count("private void restorePreviousReport(")==1
    match=EXTRACT.search(source)
    assert match is not None and len(match[0])<4000
    template=(root/"BatchRetainedUiHarness.java.in").read_text(encoding="utf-8")
    assert template.count(METHOD_MARKER)==1
    with tempfile.TemporaryDirectory(prefix="onhand-r055-host-") as td:
        case=pathlib.Path(td)/"BatchRetainedUiHarness.java"
        case.write_text(template.replace(METHOD_MARKER,match[0]),encoding="utf-8")
        executable=shutil.which("javac")
        tool=([executable,"--release","17"] if executable else
              ["java","-m","jdk.compiler/com.sun.tools.javac.Main","-source","17","-target","17","-Xlint:-options"])
        compiler=subprocess.run(tool+[str(case)],capture_output=True,text=True,timeout=20,check=False)
        if compiler.returncode!=0:
            print(compiler.stderr,file=sys.stderr);return 2
        app=subprocess.run(["java","-cp",td,"BatchRetainedUiHarness"],capture_output=True,text=True,timeout=10,check=False)
        if app.returncode!=0:
            print(app.stderr,file=sys.stderr);return 3
        if app.stdout.count("persistent UI-state controls 16 passed")!=1:return 4
        print(app.stdout,end="")
        return 0
if __name__=="__main__":
    if len(sys.argv)!=2:raise SystemExit(2)
    raise SystemExit(check(pathlib.Path(sys.argv[1])))
