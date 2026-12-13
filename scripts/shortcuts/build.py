"""Build the generic Apple Shortcut on macOS without accessing a Shortcuts library."""

from pathlib import Path
import plistlib
import subprocess
from tempfile import TemporaryDirectory
from uuid import uuid5, NAMESPACE_URL

TARGET = Path(__file__).resolve().parents[2] / "public" / "Baby Care.shortcut"
CHOICES = {
    "Check status": "status",
    "Wet diaper": "wet",
    "Dirty diaper": "dirty",
    "Wet and dirty diaper": "both",
    "Start sleep": "sleep",
    "Wake up": "wake",
    "Bottle": "bottle",
    "Nurse on left": "nurse-left",
    "Nurse on right": "nurse-right",
    "Finish nursing": "finish-feed",
    "Start pumping": "pump",
    "Finish pumping": "finish-pump",
    "Weight": "weight",
    "Length": "length",
    "Head circumference": "head",
    "Doctor visit": "visit",
    "Vaccine": "vaccine",
    "Care note": "note",
}
PROMPTS = {
    "bottle": ("amountMl", "How many milliliters did baby drink?"),
    "finish-pump": ("amountMl", "How many milliliters did you pump?"),
    "weight": ("value", "How much does baby weigh in grams?"),
    "length": ("value", "How long is baby in centimeters?"),
    "head": ("value", "What is baby’s head circumference in centimeters?"),
    "visit": ("text", "What should we record from the doctor visit?"),
    "vaccine": ("text", "Which vaccine did baby receive?"),
    "note": ("text", "What would you like to remember?"),
}


def identifier(label):
    return str(uuid5(NAMESPACE_URL, f"openbabybuddy/baby-care/{label}")).upper()


def text(value):
    return {"WFSerializationType": "WFTextTokenString", "Value": {"string": value}}


def reference(output, prefix="", suffix=""):
    """Shortcuts stores a magic variable as one object character with a range."""
    field = text(prefix + "\uFFFC" + suffix)
    field["Value"]["attachmentsByRange"] = {f"{{{len(prefix)}, 1}}": output}
    return field


def fields(**values):
    items = [
        {"WFItemType": 3 if key in ("amountMl", "value") else 0, "WFKey": text(key), "WFValue": value}
        for key, value in values.items()
    ]
    return {"WFSerializationType": "WFDictionaryFieldValue",
            "Value": {"WFDictionaryFieldValueItems": items}}


def workflow():
    actions, questions = [], []

    def action(kind, output=None, **params):
        if output:
            params.update(CustomOutputName=output, UUID=identifier(output))
        actions.append({"WFWorkflowActionIdentifier": f"is.workflow.actions.{kind}",
                        "WFWorkflowActionParameters": params})
        if output:
            return {"Type": "ActionOutput", "OutputName": output, "OutputUUID": params["UUID"]}

    def setup(name, prompt):
        questions.append({"Category": "Parameter", "ActionIndex": len(actions),
                          "ParameterKey": "WFTextActionText", "Text": prompt, "DefaultValue": ""})
        return action("gettext", name, WFTextActionText="")

    origin = setup("Server", "Paste your OpenBabyBuddy HTTPS address, including any port. Use only the address of your own server.")
    token = setup("Token", "Paste your personal shortcut token from OpenBabyBuddy. Keep this shortcut private.")
    server = action("text.replace", "Server address", WFInput=reference(origin),
                    WFReplaceTextFind=r"/+$", WFReplaceTextReplace="", WFReplaceTextRegularExpression=True)
    guard, menu = identifier("https"), identifier("choice")
    action("conditional", GroupingIdentifier=guard, WFControlFlowMode=0, WFCondition=8,
           WFConditionalActionString="https://",
           WFInput={"Type": "Variable", "Variable": {"WFSerializationType": "WFTextTokenAttachment",
                                                     "Value": server}})
    action("choosefrommenu", GroupingIdentifier=menu, WFControlFlowMode=0, WFMenuPrompt="Baby care",
           WFMenuItems=[{"WFItemType": 0, "WFValue": label} for label in CHOICES])
    for label, command in CHOICES.items():
        action("choosefrommenu", GroupingIdentifier=menu, WFControlFlowMode=1, WFMenuItemTitle=label)
        body = {"action": text(command)}
        if command in PROMPTS:
            key, prompt = PROMPTS[command]
            kind = "Text" if key == "text" else "Number"
            answer = action("ask", f"{label} input", WFInputType=kind, WFAskActionPrompt=prompt)
            body[key] = reference(answer)

        action("downloadurl", f"{label} response", WFURL=reference(server, suffix="/api/shortcut"),
               WFHTTPMethod="POST", WFHTTPBodyType="JSON", WFJSONValues=fields(**body),
               WFHTTPHeaders=fields(Authorization=reference(token, prefix="Bearer "),
                                    Accept=text("text/plain"), **{"Content-Type": text("application/json")}))

    response = action("choosefrommenu", "Server reply", GroupingIdentifier=menu, WFControlFlowMode=2)
    action("showresult", Text=reference(response))
    action("conditional", GroupingIdentifier=guard, WFControlFlowMode=1)
    action("showresult", Text="Open Baby Care in Shortcuts and set the first Text field to your private HTTPS address.")
    action("conditional", GroupingIdentifier=guard, WFControlFlowMode=2)
    return {
        "WFWorkflowName": "Baby Care", "WFWorkflowActions": actions,
        "WFWorkflowTypes": ["Watch"], "WFWorkflowImportQuestions": questions,
        "WFWorkflowIcon": {"WFWorkflowIconGlyphNumber": 59754, "WFWorkflowIconStartColor": 431817727},
        "WFWorkflowClientVersion": "3036.0.4.2", "WFWorkflowMinimumClientVersion": 900,
        "WFWorkflowMinimumClientVersionString": "900", "WFWorkflowHasShortcutInputVariables": False,
        "WFWorkflowInputContentItemClasses": [], "WFWorkflowOutputContentItemClasses": [],
    }


if __name__ == "__main__":
    with TemporaryDirectory(dir=Path(__file__).parent) as temp:
        source = Path(temp) / TARGET.name
        source.write_bytes(plistlib.dumps(workflow(), fmt=plistlib.FMT_BINARY))
        subprocess.run(["plutil", "-lint", source], check=True)
        signed = Path(temp) / "signed.shortcut"
        subprocess.run(["shortcuts", "sign", "--mode", "anyone", "-i", source, "-o", signed], check=True)
        if not signed.read_bytes().startswith(b"AEA1"):
            raise SystemExit("Missing Apple archive signature")
        signed.chmod(0o644)
        signed.replace(TARGET)
