"""Runtime configuration. Secrets stay in the local data directory or env."""

from __future__ import annotations

import json
import os
import secrets
import tempfile
from dataclasses import dataclass
from pathlib import Path

DEFAULT_HOST = "0.0.0.0"
DEFAULT_PORT = 8000
CONFIG_FILENAME = "config.json"
DB_FILENAME = "anban.db"


@dataclass(frozen=True)
class RuntimeConfig:
    host: str
    port: int
    data_dir: Path
    elder_token: str
    family_token: str

    @property
    def config_path(self) -> Path:
        return self.data_dir / CONFIG_FILENAME

    @property
    def db_path(self) -> Path:
        return self.data_dir / DB_FILENAME


def _read_config_file(path: Path) -> tuple[str, str] | None:
    if not path.exists():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        raise RuntimeError(f"invalid runtime config file: {path}") from exc
    if not isinstance(data, dict):
        raise RuntimeError(f"invalid runtime config file: {path}")
    elder = data.get("elderToken")
    family = data.get("familyToken")
    if not isinstance(elder, str) or not isinstance(family, str):
        raise RuntimeError(f"invalid runtime config file: {path}")
    if not elder or not family or elder == family:
        raise RuntimeError(f"invalid runtime config file: {path}")
    return elder, family


def _write_config_file(path: Path, elder: str, family: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    payload = json.dumps(
        {"elderToken": elder, "familyToken": family},
        ensure_ascii=False,
        indent=2,
    )
    temp_path = path.with_suffix(".tmp")
    temp_path.write_text(payload + "\n", encoding="utf-8")
    try:
        os.chmod(temp_path, 0o600)
    except OSError:
        pass
    os.replace(temp_path, path)


def _resolve_tokens(data_dir: Path) -> tuple[str, str]:
    env_elder = os.environ.get("ANBAN_ELDER_TOKEN")
    env_family = os.environ.get("ANBAN_FAMILY_TOKEN")
    if (env_elder is None) != (env_family is None):
        raise RuntimeError(
            "set both ANBAN_ELDER_TOKEN and ANBAN_FAMILY_TOKEN, or neither"
        )
    if env_elder is not None:
        if not env_elder or not env_family or env_elder == env_family:
            raise RuntimeError("elder and family tokens must be non-empty and distinct")
        if any(ch.isspace() for ch in env_elder + env_family):
            raise RuntimeError("tokens must not contain whitespace")
        return env_elder, env_family

    config_path = data_dir / CONFIG_FILENAME
    existing = _read_config_file(config_path)
    if existing is not None:
        return existing

    elder = secrets.token_urlsafe(32)
    family = secrets.token_urlsafe(32)
    _write_config_file(config_path, elder, family)
    return elder, family


def load_config(
    *, host: str | None = None, port: int | None = None, data_dir: str | None = None
) -> RuntimeConfig:
    resolved_host = host or os.environ.get("ANBAN_HOST") or DEFAULT_HOST
    raw_port = port if port is not None else os.environ.get("ANBAN_PORT", DEFAULT_PORT)
    try:
        resolved_port = int(raw_port)
    except (TypeError, ValueError) as exc:
        raise RuntimeError("port must be an integer") from exc
    if not 0 <= resolved_port <= 65535:
        raise RuntimeError("port must be between 0 and 65535")

    raw_dir = data_dir or os.environ.get("ANBAN_DATA_DIR")
    resolved_dir = Path(
        raw_dir or (Path(tempfile.gettempdir()) / "anban-v2")
    ).expanduser().resolve()
    resolved_dir.mkdir(parents=True, exist_ok=True)
    elder, family = _resolve_tokens(resolved_dir)

    return RuntimeConfig(
        host=resolved_host,
        port=resolved_port,
        data_dir=resolved_dir,
        elder_token=elder,
        family_token=family,
    )
