"""Command-line entry point for the Anban V2 B-side backend."""

from __future__ import annotations

import argparse
import signal
import sys
import threading
from pathlib import Path

from anban import __version__
from anban.config import load_config
from anban.http_server import AnbanHTTPServer
from anban.store import ReminderStore
from anban.ws import WsHub


def build_server(
    *,
    host: str,
    port: int | None,
    data_dir: str | None = None,
    quiet: bool = False,
    web_dir: Path | None = None,
):
    config = load_config(host=host, port=port, data_dir=data_dir)
    if web_dir is None:
        web_dir = Path(__file__).resolve().parent.parent / "web"
    store = ReminderStore(config.db_path)
    hub = WsHub()
    try:
        httpd = AnbanHTTPServer(
            (config.host, config.port),
            elder_token=config.elder_token,
            family_token=config.family_token,
            store=store,
            hub=hub,
            web_dir=web_dir,
            quiet=quiet,
        )
    except Exception:
        store.close()
        raise
    return httpd, store, hub, config


def main(argv: list[str] | None = None) -> int:
    import os
    local = Path(__file__).resolve().parents[1] / "android" / "local.properties"
    if not os.getenv("XIAOAN_ASSIST_KEY") and local.is_file():
        for line in local.read_text(encoding="utf-8-sig").splitlines():
            name, _, value = line.partition("=")
            if name.strip() == "xiaoan.test.apiKey" and value.strip().startswith("sk-"):
                os.environ["XIAOAN_ASSIST_KEY"] = value.strip()
    parser = argparse.ArgumentParser(description="Anban V2 backend")
    parser.add_argument("--host", default=None, help="bind host (default 0.0.0.0)")
    parser.add_argument("--port", type=int, default=None, help="bind port (default 8000)")
    parser.add_argument("--data-dir", default=None, help="local data directory")
    parser.add_argument("--quiet", action="store_true", help="disable access logs")
    args = parser.parse_args(argv)

    try:
        httpd, store, hub, config = build_server(
            host=args.host or "",
            port=args.port,
            data_dir=args.data_dir,
            quiet=args.quiet,
        )
        httpd.local_family_demo = os.getenv("XIAOAN_LOCAL_FAMILY_DEMO") == "1"
    except Exception as exc:
        sys.stderr.write(f"startup failed: {exc}\n")
        return 1

    bound_host, bound_port = httpd.server_address[:2]
    sys.stderr.write(f"Anban V2 backend {__version__} listening on {bound_host}:{bound_port}\n")
    sys.stderr.write(f"family page: http://127.0.0.1:{bound_port}/family\n")
    sys.stderr.write(f"data dir: {config.data_dir}\n")
    sys.stderr.write(f"runtime config: {config.config_path}\n")
    sys.stderr.flush()

    stop_lock = threading.Lock()
    stopping = {"value": False}

    def request_stop(_signum=None, _frame=None) -> None:
        with stop_lock:
            if stopping["value"]:
                return
            stopping["value"] = True
        threading.Thread(target=httpd.shutdown, daemon=True).start()

    for sig_name in ("SIGINT", "SIGTERM"):
        sig = getattr(signal, sig_name, None)
        if sig is not None:
            try:
                signal.signal(sig, request_stop)
            except (ValueError, OSError):
                pass

    try:
        httpd.serve_forever(poll_interval=0.2)
    except KeyboardInterrupt:
        pass
    finally:
        httpd.server_close()
        hub.close_all()
        store.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
