"""Detached launcher used by start-local.ps1.

Uses close_fds and explicit log handles so the long-running server never holds
the caller's stdout/stderr pipes (important when start-local.ps1 is captured by
another script or automation).
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
from pathlib import Path


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--server", required=True)
    parser.add_argument("--host", required=True)
    parser.add_argument("--port", required=True)
    parser.add_argument("--data-dir", required=True)
    parser.add_argument("--out-log", required=True)
    parser.add_argument("--err-log", required=True)
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()

    server_path = str(Path(args.server).resolve())
    data_dir = Path(args.data_dir).resolve()
    data_dir.mkdir(parents=True, exist_ok=True)
    out_log = Path(args.out_log).resolve()
    err_log = Path(args.err_log).resolve()
    out_log.parent.mkdir(parents=True, exist_ok=True)
    err_log.parent.mkdir(parents=True, exist_ok=True)

    command = [
        sys.executable,
        "-B",
        server_path,
        "--host",
        args.host,
        "--port",
        str(args.port),
        "--data-dir",
        str(data_dir),
    ]
    if args.quiet:
        command.append("--quiet")

    env = os.environ.copy()
    env["PYTHONDONTWRITEBYTECODE"] = "1"
    kwargs = {
        "stdin": subprocess.DEVNULL,
        "close_fds": True,
        "cwd": str(Path(server_path).parent.parent.parent),
        "env": env,
    }
    if os.name == "nt":
        kwargs["creationflags"] = (
            subprocess.CREATE_NO_WINDOW | subprocess.CREATE_NEW_PROCESS_GROUP
        )
    else:
        kwargs["start_new_session"] = True

    with out_log.open("wb") as out_handle, err_log.open("wb") as err_handle:
        process = subprocess.Popen(command, stdout=out_handle, stderr=err_handle, **kwargs)

    sys.stdout.write(json.dumps({"pid": process.pid}) + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
