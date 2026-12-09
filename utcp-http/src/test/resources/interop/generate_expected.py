"""Writes the Python SDK results that JsonExampleInteropTest compares against.

Run once with the Python SDK installed (see README.md); the Maven build only reads the committed results.
"""

import copy
import json
import logging
import pathlib
import re
import sys

import utcp_http  # noqa: F401  (importing the plugin registers the http call template type)
from utcp.data.utcp_manual import UtcpManualSerializer

HERE = pathlib.Path(__file__).resolve().parent
SOURCES = ["sample_tools.json", "newsapi_manual.json", "for_tool_providers_manual.json"]
LEGACY = ["newsapi_manual.json"]
GENERATED_NAME = re.compile(r"^[0-9a-f]{32}$")


def migrate(manual):
    """Applies the manual migration of the specification (docs/migration-v0.1-to-v1.0.md, step 4).

    The top-level version becomes manual_version, each tool_provider becomes tool_call_template and its
    provider_type becomes call_template_type. The Java test applies the same renames.
    """
    manual = copy.deepcopy(manual)
    if "version" in manual:
        manual["manual_version"] = manual.pop("version")
    for tool in manual["tools"]:
        template = tool.pop("tool_provider")
        template["call_template_type"] = template.pop("provider_type")
        tool["tool_call_template"] = template
    return manual


def normalize(value):
    """Drops null fields (the Java library omits them) and masks generated call template names."""
    if isinstance(value, dict):
        out = {k: normalize(v) for k, v in value.items() if v is not None}
        if "call_template_type" in out and GENERATED_NAME.match(str(out.get("name", ""))):
            out["name"] = "<generated>"
        return out
    if isinstance(value, list):
        return [normalize(v) for v in value]
    return value


def serialize(manual):
    serializer = UtcpManualSerializer()
    return normalize(serializer.to_dict(serializer.validate_dict(manual)))


def write(name, value):
    target = HERE / "expected" / name
    target.parent.mkdir(exist_ok=True)
    target.write_text(json.dumps(value, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {target}", file=sys.stderr)


def main():
    logging.disable(logging.CRITICAL)
    sources = {name: json.loads((HERE / "source" / name).read_text(encoding="utf-8")) for name in SOURCES}
    accepted = {}
    for name, manual in sources.items():
        try:
            UtcpManualSerializer().validate_dict(manual)
            accepted[name] = True
        except Exception:  # the SDK raises its own validation error type
            accepted[name] = False
    write("accepted_as_is.json", accepted)
    for name in LEGACY:
        write(name.replace(".json", ".migrated.json"), serialize(migrate(sources[name])))
    write("for_tool_providers_manual.json", serialize(sources["for_tool_providers_manual.json"]))


if __name__ == "__main__":
    main()
