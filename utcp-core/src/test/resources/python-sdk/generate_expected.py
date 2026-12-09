"""Writes the Python SDK results that the Python comparison tests of utcp-core compare against.

Run once with the Python SDK installed (see README.md); the Maven build only reads the committed results.
"""

import json
import logging
import os
import pathlib
import sys

from utcp.data.utcp_client_config import UtcpClientConfig
from utcp.exceptions import UtcpVariableNotFound
from utcp.implementations.default_variable_substitutor import DefaultVariableSubstitutor
from utcp.implementations.utcp_client_implementation import _sanitize_manual_name

HERE = pathlib.Path(__file__).resolve().parent


def manual_names(names):
    substitutor = DefaultVariableSubstitutor()
    results = []
    for name in names:
        normalized = _sanitize_manual_name(name)
        required = substitutor.find_required_variables("$API_KEY", normalized)
        results.append({"name": name, "normalized": normalized, "api_key_variable": required[0]})
    return results


def substitution(cases):
    substitutor = DefaultVariableSubstitutor()
    results = {}
    for case in cases:
        os.environ.clear()
        os.environ.update(case["environment"])
        config = UtcpClientConfig(variables=case["variables"])
        result = {"required": sorted(set(substitutor.find_required_variables(case["value"], case["namespace"])))}
        try:
            result["value"] = substitutor.substitute(case["value"], config, case["namespace"])
        except UtcpVariableNotFound as error:
            result["missing"] = error.variable_name
        results[case["id"]] = result
    return results


def write(name, value):
    target = HERE / "expected" / name
    target.parent.mkdir(exist_ok=True)
    target.write_text(json.dumps(value, indent=2, ensure_ascii=True) + "\n", encoding="utf-8")
    print(f"wrote {target}", file=sys.stderr)


def main():
    logging.disable(logging.CRITICAL)
    cases = json.loads((HERE / "cases.json").read_text(encoding="utf-8"))
    write("manual_names.json", manual_names(cases["manual_names"]))
    write("substitution.json", substitution(cases["substitution"]))


if __name__ == "__main__":
    main()
