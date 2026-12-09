"""Writes the Python SDK conversion results that OpenApiPythonComparisonTest compares against.

Run once with the Python SDK installed (see README.md); the Maven build only reads the committed results.
"""

import json
import logging
import pathlib
import re
import sys

from utcp.data.utcp_manual import UtcpManualSerializer
from utcp_http.openapi_converter import OpenApiConverter

HERE = pathlib.Path(__file__).resolve().parent
INPUTS = ["openapi3_store.json", "swagger2_store.json"]
GENERATED_NAME = re.compile(r"^[0-9a-f]{32}$")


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


def main():
    logging.disable(logging.CRITICAL)
    for name in INPUTS:
        document = json.loads((HERE / name).read_text(encoding="utf-8"))
        manual = OpenApiConverter(document).convert()
        result = normalize(UtcpManualSerializer().to_dict(manual))
        target = HERE / "expected" / name
        target.parent.mkdir(exist_ok=True)
        target.write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        print(f"wrote {target}", file=sys.stderr)


if __name__ == "__main__":
    main()
