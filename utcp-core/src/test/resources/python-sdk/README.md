# Manual names and variable substitution compared with the Python SDK

`PythonSdkComparisonTest` runs the manual name normalization and the variable substitution on the inputs in
`cases.json` and compares the results with those of the Python SDK in `expected/`. The inputs were written for this
project.

`generate_expected.py` produced the files in `expected/` with `utcp` 1.2.0 from PyPI, the version of python-utcp commit
`bb8e2f6`. It calls the manual name normalization of the client implementation and `DefaultVariableSubstitutor`, with
the process environment replaced by the `environment` of each case. The Maven build does not run Python. To generate the files again, install the packages into a throwaway Python environment and run the script from this directory:

```sh
pip install "utcp==1.2.0"
python -I generate_expected.py
```
