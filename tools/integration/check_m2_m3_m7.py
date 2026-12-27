"""Check committed M2/M3/M7 snapshots in an isolated directory, without changing branches."""

import argparse
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile


ROOT = Path(__file__).resolve().parents[2]
TESTS = (
    "IncomingConnectionHandlerTest,OutgoingFileSenderTest,TransferPayloadCodecTest,"
    "PeerConnectionTest,TransferHeaderTest,FinalAckAuthenticatorTest,"
    "SignedTransferIntegrationTest,KeyPairManagerTest,IdentityCreationTest,CryptoArchitectureTest,"
    "IdentityRuntimeIntegrationTest,TransferHistoryIntegrationTest"
)


def git(*arguments, required=True):
    result = subprocess.run(["git", *arguments], cwd=ROOT, capture_output=True)
    if required and result.returncode:
        raise RuntimeError(result.stderr.decode("utf-8", errors="replace").strip())
    return result


def revision(reference):
    return git("rev-parse", "--verify", "--end-of-options", reference + "^{commit}").stdout.decode().strip()


def blob(commit, name):
    result = git("show", f"{commit}:{name}", required=False)
    return result.stdout if result.returncode == 0 else None


def inside(root, name):
    destination = (root / name).resolve()
    if not destination.is_relative_to(root):
        raise RuntimeError(f"Path escapes the isolated directory: {name}")
    return destination


def same_content(name, left, right):
    # git archive may apply Windows checkout line endings to text files.
    if left is not None and right is not None and Path(name).suffix in (".java", ".md", ".py", ".txt", ".xml"):
        return left.replace(b"\r\n", b"\n") == right.replace(b"\r\n", b"\n")
    return left == right


def overlay_m3(root, m3, m7, allow_doc_conflicts):
    """Apply M3-only committed changes, refusing to overwrite different M7/M2 edits."""
    base = git("merge-base", m3, m7).stdout.decode().strip()
    names = git("diff", "--name-only", "--no-renames", "-z", base, m3).stdout.decode("utf-8").split("\0")
    allowed = (
        "src/main/java/com/encryptedlan/crypto/",
        "src/test/java/com/encryptedlan/crypto/",
        "src/main/java/com/encryptedlan/transfer/protocol/",
        "src/test/java/com/encryptedlan/transfer/protocol/",
        "docs/crypto/", "docs/integration/", "tools/integration/",
    )
    applied = []
    skipped_documents = []
    document_conflicts = []
    other_modules = []
    for name in filter(None, names):
        if name != "pom.xml" and not name.startswith(allowed):
            # M3 may have merged newer develop commits. Other modules come from
            # the pinned M2/M7 snapshots, not from the M3 component overlay.
            other_modules.append(name)
            continue
        path = inside(root, name)
        original, updated = blob(base, name), blob(m3, name)
        present = path.read_bytes() if path.is_file() else None
        compatible = same_content(name, present, original) or same_content(name, present, updated)
        # This harness verifies executable integration, not competing document edits.
        if name.startswith(("docs/", "tools/integration/")):
            skipped_documents.append(name)
            if name.startswith("docs/") and not compatible:
                if not allow_doc_conflicts:
                    raise RuntimeError(f"M3 document conflict needs review: {name}")
                document_conflicts.append(name)
            continue
        if not compatible:
            raise RuntimeError(f"M3 overlay conflicts with another branch: {name}")
        # The M3 certificate builder needs its declared Maven dependency too.
        # The same compatibility check refuses to overwrite divergent M2/M7 POM edits.
        if updated is None:
            if path.exists():
                path.unlink()
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(updated)
        applied.append(name)
    return applied, skipped_documents, document_conflicts, other_modules


def inject_real_codec(root):
    """Adapt only the temporary M7 test fixtures; keep their raw-message helpers."""
    adapted = []
    for name in ("IncomingConnectionHandlerTest.java", "OutgoingFileSenderTest.java"):
        path = root / "src/test/java/com/encryptedlan/transfer" / name
        original = path.read_text(encoding="utf-8")
        if "new TestPayloadCodec()" not in original:
            if "new TransferPayloadCodec()" in original and "TestPayloadCodec codec" not in original:
                adapted.append({"file": name, "mode": "already-production"})
                continue
            raise RuntimeError(f"M7 fixture changed; inspect before adapting it: {name}")
        updated = original.replace("TestPayloadCodec codec", "TransferPayloadCodec codec")
        updated = updated.replace("new TestPayloadCodec()", "new TransferPayloadCodec()")
        updated = updated.replace("Only the M2 codec and contacts are test doubles.",
                                  "Production M2 codec injected for this isolated review; contacts are fixtures.")
        path.write_text(updated, encoding="utf-8")
        adapted.append({"file": name, "mode": "temporary-injection"})
    return adapted


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--m2-ref", default="origin/feature/m2-framing-protocol")
    parser.add_argument("--m3-ref", default="HEAD")
    parser.add_argument("--m7-ref", default="origin/develop",
                        help="M7 snapshot; defaults to merged develop including TransferRuntime")
    parser.add_argument("--allow-doc-conflicts", action="store_true",
                        help="Test code despite conflicts under docs/; report them without resolving them")
    arguments = parser.parse_args()
    commits = {"m2": revision(arguments.m2_ref), "m3": revision(arguments.m3_ref),
               "m7": revision(arguments.m7_ref)}
    print("COMMITTED_SNAPSHOTS", json.dumps(commits), flush=True)
    merged = git("merge-tree", "--write-tree", "--name-only", commits["m7"], commits["m2"], required=False)
    if merged.returncode not in (0, 1):
        raise RuntimeError(merged.stderr.decode("utf-8", errors="replace"))
    lines = merged.stdout.decode("utf-8").splitlines()
    tree = lines[0]
    conflicts = []
    if merged.returncode:
        for line in lines[1:]:
            if not line:
                break
            conflicts.append(line)
        if not (arguments.allow_doc_conflicts and conflicts
                and all(name.startswith("docs/") for name in conflicts)):
            raise RuntimeError("Branch conflicts need review: " + ", ".join(conflicts))
        print("UNRESOLVED_DOCUMENT_CONFLICTS", json.dumps(conflicts), flush=True)
    archive = git("archive", "--format=zip", tree).stdout
    report = {"commits": commits, "m2_m7_tree": tree, "unresolved_conflicts": conflicts,
              "merge_ready": not conflicts, "test_selector": TESTS}
    with tempfile.TemporaryDirectory(prefix="elan-interop-") as directory:
        root = Path(directory).resolve()
        assert root.parent == Path(tempfile.gettempdir()).resolve()
        with zipfile.ZipFile(io.BytesIO(archive)) as bundle:
            for entry in bundle.infolist():
                inside(root, entry.filename)
            bundle.extractall(root)
        applied, skipped, document_conflicts, other_modules = overlay_m3(
                root, commits["m3"], commits["m7"], arguments.allow_doc_conflicts)
        report["m3_overlay"] = applied
        report["m3_documents_and_tools_not_applied"] = skipped
        report["m3_other_module_changes_not_applied"] = other_modules
        report["unresolved_conflicts"] = sorted(set(conflicts + document_conflicts))
        report["merge_ready"] = not report["unresolved_conflicts"]
        report["temporary_test_adaptations"] = inject_real_codec(root)
        command = ["mvn", "-B", "-Dtest=" + TESTS, "test"]
        if os.name == "nt":
            command = ["cmd", "/c", *command]
        process = subprocess.Popen(command, cwd=root, stdout=subprocess.PIPE,
                                   stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
        try:
            for line in process.stdout:
                if not line.startswith(("Key 1 :", "Key 2 :")):
                    print(line, end="", flush=True)
            report["maven_exit_code"] = process.wait()
        finally:
            if process.poll() is None:
                process.kill()
                process.wait()
        totals = dict(tests=0, failures=0, errors=0, skipped=0)
        for file in (root / "target/surefire-reports").glob("TEST-*.xml"):
            suite = ET.parse(file).getroot()
            for key in totals:
                totals[key] += int(suite.attrib.get(key, 0))
        report["results"] = totals
        report["tests_passed"] = (report["maven_exit_code"] == 0 and totals["tests"] > 0
                                  and totals["failures"] == 0 and totals["errors"] == 0)
        report["merge_ready"] = not report["unresolved_conflicts"] and report["tests_passed"]
    output = ROOT / "target/integration/m2-m3-m7-review.json"
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print("REVIEW_REPORT", output, flush=True)
    print("RESULTS", json.dumps(totals), flush=True)
    if not report["tests_passed"]:
        return 1
    return 0


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    try:
        sys.exit(main())
    except RuntimeError as error:
        print("REVIEW_BLOCKED:", error, file=sys.stderr)
        sys.exit(1)
