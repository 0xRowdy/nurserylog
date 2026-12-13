"""Check the shipped macOS archive's signature and compare its payload to the source."""

import plistlib
from subprocess import check_output
from tempfile import TemporaryDirectory
from pathlib import Path

from build import TARGET, workflow

# Apple's signed shortcut format uses an AEA archive with a DER certificate chain.
data = TARGET.read_bytes()
assert data.startswith(b"AEA1")
metadata = plistlib.loads(data[12:12 + int.from_bytes(data[8:12], "little")])
certificate = metadata["SigningCertificateChain"][0]
pubkey = check_output(["openssl", "x509", "-inform", "DER", "-pubkey", "-noout"], input=certificate)
encoded = check_output(["openssl", "pkey", "-pubin", "-outform", "DER"], input=pubkey)
point = encoded[-65:]  # Uncompressed P-256 point, as required by aea.
assert point[0] == 4
archive = check_output(["aea", "decrypt", "-i", TARGET, "-sign-pub-value", "hex:" + point.hex()])
assert check_output(["aa", "list"], input=archive).strip() == b"Shortcut.wflow"
with TemporaryDirectory(dir=Path(__file__).parent) as folder:
    check_output(["aa", "extract", "-d", folder], input=archive)
    actual = plistlib.loads((Path(folder) / "Shortcut.wflow").read_bytes())

expected = workflow()
for key in ("WFWorkflowTypes", "WFWorkflowImportQuestions", "WFWorkflowActions"):
    assert actual[key] == expected[key], key + " changed; rebuild Baby Care on macOS."

actions = actual["WFWorkflowActions"]
for index, question in enumerate(actual["WFWorkflowImportQuestions"]):
    assert question["ActionIndex"] == index
    assert question["DefaultValue"] == ""
    assert actions[index]["WFWorkflowActionParameters"][question["ParameterKey"]] == ""
assert len(actual["WFWorkflowImportQuestions"]) == 2

# Check the API contract separately from the generator, including the type of
# each answer and the connection from the live prompt to its request body.
commands = {
    "status", "wet", "dirty", "both", "sleep", "wake", "bottle", "nurse-left", "nurse-right",
    "finish-feed", "pump", "finish-pump", "weight", "length", "head", "visit", "vaccine", "note",
}
for i, action in enumerate(actions):
    if not action["WFWorkflowActionIdentifier"].endswith(".downloadurl"):
        continue
    params = action["WFWorkflowActionParameters"]
    assert params["WFHTTPMethod"] == "POST" and params["WFHTTPBodyType"] == "JSON"
    assert params["WFURL"]["Value"]["string"] == "\uFFFC/api/shortcut"
    fields = {x["WFKey"]["Value"]["string"]: x for x in params["WFJSONValues"]["Value"]["WFDictionaryFieldValueItems"]}
    command = fields.pop("action")["WFValue"]["Value"]["string"]
    commands.remove(command)
    if command in ("weight", "length", "head"):
        key = "value"
    elif command in ("visit", "vaccine", "note"):
        key = "text"
    elif command in ("bottle", "finish-pump"):
        key = "amountMl"
    else:
        assert not fields
        continue
    assert list(fields) == [key]
    assert fields[key]["WFItemType"] == (0 if key == "text" else 3)
    answer = fields[key]["WFValue"]["Value"]["attachmentsByRange"]["{0, 1}"]
    prompt = actions[i - 1]
    assert prompt["WFWorkflowActionIdentifier"].endswith(".ask")
    assert prompt["WFWorkflowActionParameters"]["UUID"] == answer["OutputUUID"]
    assert prompt["WFWorkflowActionParameters"]["WFInputType"] == ("Text" if key == "text" else "Number")
assert not commands
print("Signature valid for the embedded key. Verified 18 actions, their input types and both blank setup fields.")
