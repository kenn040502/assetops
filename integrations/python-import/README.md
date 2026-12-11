# AssetOps CSV import (Python)

A command-line tool that validates a CSV of equipment records and creates the assets in AssetOps
through its REST API. It uses the Python standard library only (Python 3.10 or later) and never
connects to the AssetOps database.

## Token

In AssetOps, sign in as an admin or supervisor, open **API tokens** and create a token:

| Mode | Scopes needed |
|---|---|
| `--offline` | none (no network) |
| dry run (default) | `assets:read` |
| `--commit` | `assets:read` and `assets:write` |

Put the token in an environment variable. The tool does not accept it as an argument, because
arguments end up in shell history and process lists.

```bash
export ASSETOPS_API_TOKEN='aop_...'               # PowerShell: $env:ASSETOPS_API_TOKEN = 'aop_...'
export ASSETOPS_BASE_URL=http://localhost:8080    # include a context path if there is one
```

## Usage

```bash
python assetops_import.py sample-assets.csv --offline   # check the file only
python assetops_import.py sample-assets.csv             # dry run: also checks sites and existing codes
python assetops_import.py sample-assets.csv --commit --report results.csv
```

The CSV must be UTF-8 (a byte-order mark from Excel is fine) with these columns:

| Column | Rule |
|---|---|
| `asset_code` | 2–40 letters, digits or hyphens, starting with a letter or digit; unique in the file; stored in upper case |
| `name` | required, at most 150 characters |
| `site_code` | an existing AssetOps site |
| `category` | `PUMP`, `COMPRESSOR`, `GENERATOR`, `PRESSURE_SENSOR`, `VALVE`, `MOTOR`, `HEAT_EXCHANGER` or `OTHER` |
| `criticality` | `LOW`, `MEDIUM`, `HIGH` or `CRITICAL` |
| `commissioned_on` | optional, `YYYY-MM-DD`, not in the future (Asia/Kuching business date) |

`invalid-assets.csv` shows each kind of problem.

## What happens on failure

| Situation | Behaviour | Exit code |
|---|---|---|
| Every row valid, created or already present | Summary printed | 0 |
| Some rows invalid or rejected by the server | Those rows are reported, the rest are still imported | 1 |
| File unreadable, missing columns, more than 5000 rows | Nothing is sent | 2 |
| Token refused (401) or not allowed (403) | Stops at once; the remaining rows are reported as *not processed* | 2 |
| Server unreachable, or 502/503/504 | Retried 3 times with backoff, then stops as above | 2 |

- **Each row is created on its own.** A rejected row does not undo or block the others.
- **Rerunning is safe:** codes that already exist are skipped, not duplicated.
- **Lost responses:** if a create request loses its response and the retry finds the code already
  registered, the row is reported as *already registered after a retried request; check it*, not as
  created.
- **Spreadsheet safety:** report cells that would start a spreadsheet formula get a leading
  apostrophe.

## Tests

```bash
python -m unittest discover -s tests -v
```

The tests run the tool against a small HTTP server in the test process, which plays the API. They
cover retries, timeouts, a 401 or 403 stopping the run, partial failures and reruns. They check that
the token never appears in output and that the enumerations and code pattern match the Java source.
