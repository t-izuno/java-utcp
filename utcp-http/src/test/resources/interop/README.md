# JSON example interoperability data

`JsonExampleInteropTest` reads the files in `source/`, writes them back, reads them again, and compares the written
manuals with the results of the Python SDK in `expected/`.

## Sources

The files in `source/` are copied without change, except where noted. They are data files, not code.

| File | Origin | Commit | License |
| --- | --- | --- | --- |
| `newsapi_manual.json` | [utcp-specification `static/manuals/newsapi_manual.json`](https://github.com/universal-tool-calling-protocol/utcp-specification/blob/4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6/static/manuals/newsapi_manual.json) | `4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6` | Apache-2.0 |
| `for_tool_providers_manual.json` | First JSON code block of [utcp-specification `docs/for-tool-providers.md`](https://github.com/universal-tool-calling-protocol/utcp-specification/blob/4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6/docs/for-tool-providers.md) (lines 24 to 53), extracted from the Markdown | `4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6` | Apache-2.0 |
| `sample_tools.json` | [python-utcp `plugins/communication_protocols/http/tests/sample_tools.json`](https://github.com/universal-tool-calling-protocol/python-utcp/blob/bb8e2f6f6f78f4f773ff383a4e065523b0b1297a/plugins/communication_protocols/http/tests/sample_tools.json) | `bb8e2f6f6f78f4f773ff383a4e065523b0b1297a` | MPL-2.0 |

The specification repository is licensed under Apache-2.0 outside its `api/` directories
([LICENSE](https://github.com/universal-tool-calling-protocol/utcp-specification/blob/4a9ed936a863a1f5d13ad8ef1b2b8a9783d459d6/LICENSE)).
`sample_tools.json` stays under the
[Mozilla Public License 2.0](https://github.com/universal-tool-calling-protocol/python-utcp/blob/bb8e2f6f6f78f4f773ff383a4e065523b0b1297a/LICENSE)
as a file of its own; no Python code or test is copied.

`newsapi_manual.json` and `sample_tools.json` use the manual format from before UTCP 1.0 (`tool_provider`, or no call
template at all). Both libraries reject them. The test also applies the manual migration of the specification
(`docs/migration-v0.1-to-v1.0.md`, step 4) to `newsapi_manual.json` and compares the migrated manual.

## Expected results

`expected/` holds what the Python SDK writes for the same input. `generate_expected.py` produced the files with
`utcp` 1.2.0, `utcp-http` 1.1.15 and `utcp-text` 1.1.0 from PyPI, the versions of python-utcp commit `bb8e2f6`. The
script drops null fields, because the Java library omits them, and replaces generated call template names with
`<generated>`. The Maven build does not run Python. To generate the files again, install the packages into a throwaway Python
environment and run the script from this directory:

```sh
pip install "utcp==1.2.0" "utcp-http==1.1.15" "utcp-text==1.1.0"
python -I generate_expected.py
```
