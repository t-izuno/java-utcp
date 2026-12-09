# OpenAPI conversion compared with the Python SDK

`OpenApiPythonComparisonTest` converts `openapi3_store.json` and `swagger2_store.json` and compares the result with the
conversion of the Python SDK in `expected/`. The two OpenAPI documents were written for this project.

`generate_expected.py` produced the files in `expected/` with `utcp` 1.2.0 and `utcp-http` 1.1.15 from PyPI, the
versions of python-utcp commit `bb8e2f6`. The script drops null fields, because the Java library omits them, and
replaces generated call template names with `<generated>`. The Maven build does not run Python. To generate the files
again:

```sh
pip install "utcp==1.2.0" "utcp-http==1.1.15"
python -I generate_expected.py
```
