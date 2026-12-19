"""评测样本加载：五件套校验、事件窗口解析与按时间匹配。

五件套：metrics.csv / traces.json / docker_stats.csv / experiment.log / label.json。
本模块的 `discover_samples` / `validate_sample` / `event_window` 只检查文件存在与事件窗口，
不读取 label 的根因字段；完整标签只在 scoring.load_label 中读取（用于事后对照）。
"""
from __future__ import annotations

import json
import re
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from pathlib import Path

REQUIRED_FILES = ("metrics.csv", "traces.json", "docker_stats.csv", "experiment.log", "label.json")
NAME_TIME_RE = re.compile(r"(?:incident|exp)_(\d{8})_(\d{6})")
TOLERANCE = timedelta(minutes=2)


@dataclass
class SampleInfo:
    name: str
    path: Path
    root: str
    missing: list[str] = field(default_factory=list)

    @property
    def complete(self) -> bool:
        return not self.missing


def validate_sample(path: Path) -> SampleInfo:
    """校验五件套：缺文件或 label.json 非法 JSON 均视为不完整。"""
    missing: list[str] = []
    for name in REQUIRED_FILES:
        if not (path / name).is_file():
            missing.append(name)
    label_path = path / "label.json"
    if label_path.is_file():
        try:
            json.loads(label_path.read_text(encoding="utf-8"))
        except Exception:
            missing.append("label.json(非法JSON)")
    return SampleInfo(name=path.name, path=path, root=str(path.parent), missing=missing)


def _looks_like_sample_dir(path: Path) -> bool:
    if NAME_TIME_RE.search(path.name):
        return True
    return any((path / f).exists() for f in REQUIRED_FILES)


def discover_samples(roots: list[str | Path]) -> list[SampleInfo]:
    """扫描样本根目录：根目录本身是样本则纳入，否则扫描其直接子目录。"""
    out: list[SampleInfo] = []
    seen: set[Path] = set()
    for root in roots:
        root_path = Path(root)
        if not root_path.is_dir():
            continue
        candidates: list[Path]
        if _looks_like_sample_dir(root_path):
            candidates = [root_path]
        else:
            try:
                candidates = sorted(
                    (p for p in root_path.iterdir() if p.is_dir() and _looks_like_sample_dir(p)),
                    key=lambda p: p.name,
                )
            except OSError:
                continue
        for path in candidates:
            resolved = path.resolve()
            if resolved in seen:
                continue
            seen.add(resolved)
            info = validate_sample(path)
            info.root = str(root_path)
            out.append(info)
    out.sort(key=lambda s: (s.name, str(s.path)))
    return out


def _parse_time(value: str | None) -> datetime | None:
    if not value:
        return None
    try:
        dt = datetime.fromisoformat(str(value).strip().replace(" ", "T"))
        return dt.replace(tzinfo=None)
    except Exception:
        return None


def event_window(path: Path) -> tuple[datetime, datetime] | None:
    """读取 label.json 的 inject_time / recover_time；缺失或非法返回 None。"""
    label_path = path / "label.json"
    if not label_path.is_file():
        return None
    try:
        node = json.loads(label_path.read_text(encoding="utf-8"))
    except Exception:
        return None
    start = _parse_time(node.get("inject_time"))
    end = _parse_time(node.get("recover_time"))
    if start is None or end is None or end < start:
        return None
    return start, end


def dir_name_time(path: Path) -> datetime | None:
    m = NAME_TIME_RE.search(path.name)
    if not m:
        return None
    try:
        return datetime.strptime(m.group(1) + "_" + m.group(2), "%Y%m%d_%H%M%S")
    except ValueError:
        return None


def distance_to_sample(sample: SampleInfo, at: datetime) -> float:
    """事故时间到样本事件窗口（或目录名时间戳）的距离（秒）。"""
    at_naive = at.replace(tzinfo=None)
    window = event_window(sample.path)
    if window is not None:
        start, end = window
        if at_naive < start:
            return (start - at_naive).total_seconds()
        if at_naive > end:
            return (at_naive - end).total_seconds()
        return 0.0
    ts = dir_name_time(sample.path)
    if ts is None:
        return float("inf")
    return abs((at_naive - ts).total_seconds())


def match_sample_by_window(
    samples: list[SampleInfo], at: datetime, tolerance: timedelta = TOLERANCE
) -> SampleInfo | None:
    """按事件窗口（±2 分钟）匹配样本；无命中返回 None。"""
    best: SampleInfo | None = None
    best_diff = float("inf")
    for sample in samples:
        diff = distance_to_sample(sample, at)
        if diff < best_diff:
            best_diff = diff
            best = sample
    if best is None or best_diff > tolerance.total_seconds():
        return None
    return best
