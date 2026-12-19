"""评测样本标准化与事件窗口匹配测试。"""
from __future__ import annotations

import json
from datetime import datetime
from pathlib import Path

from agentops_agent.eval import sample_loader


def make_sample(dirpath: Path, with_label: bool = True, label: dict | None = None) -> Path:
    dirpath.mkdir(parents=True, exist_ok=True)
    (dirpath / "metrics.csv").write_text("timestamp,metric,value\n", encoding="utf-8")
    (dirpath / "traces.json").write_text("{}", encoding="utf-8")
    (dirpath / "docker_stats.csv").write_text("timestamp,container,mem_usage_mb,cpu_percent\n",
                                              encoding="utf-8")
    (dirpath / "experiment.log").write_text("", encoding="utf-8")
    if with_label:
        (dirpath / "label.json").write_text(
            json.dumps(label or {"inject_time": "2026-12-14T23:00:25+08:00",
                                 "recover_time": "2026-12-14T23:01:48+08:00"}, ensure_ascii=False),
            encoding="utf-8")
    return dirpath


def test_complete_sample_passes(tmp_path):
    sample = make_sample(tmp_path / "exp_20261214_230015_L3_cpu_product-service")
    info = sample_loader.validate_sample(sample)
    assert info.complete
    assert info.missing == []


def test_missing_file_is_rejected(tmp_path):
    sample = make_sample(tmp_path / "exp_20261214_230015_L3_cpu_product-service")
    (sample / "traces.json").unlink()
    info = sample_loader.validate_sample(sample)
    assert not info.complete
    assert "traces.json" in info.missing


def test_invalid_label_json_is_rejected(tmp_path):
    sample = make_sample(tmp_path / "exp_20261214_230015_L3_cpu_product-service")
    (sample / "label.json").write_text("{bad json", encoding="utf-8")
    info = sample_loader.validate_sample(sample)
    assert not info.complete
    assert any(m.startswith("label.json") for m in info.missing)


def test_discover_scans_root_and_direct_sample(tmp_path):
    root = tmp_path / "batch"
    make_sample(root / "exp_20261214_230015_L3_cpu_product-service")
    make_sample(root / "exp_20261214_230208_L3_cpu_order-service")
    found = sample_loader.discover_samples([root])
    assert [s.name for s in found] == [
        "exp_20261214_230015_L3_cpu_product-service",
        "exp_20261214_230208_L3_cpu_order-service",
    ]
    direct = make_sample(tmp_path / "single_incident")
    found_direct = sample_loader.discover_samples([direct])
    assert [s.name for s in found_direct] == ["single_incident"]


def test_event_window_match_with_tolerance(tmp_path):
    sample = make_sample(tmp_path / "exp_20261214_230015_L3_cpu_product-service")
    info = sample_loader.validate_sample(sample)
    assert info.complete

    # 窗口内命中
    hit = sample_loader.match_sample_by_window([info], datetime(2026, 12, 14, 23, 0, 40))
    assert hit is not None and hit.name == sample.name
    # 恢复后 1 分钟内（容差 2 分钟）命中
    hit2 = sample_loader.match_sample_by_window([info], datetime(2026, 12, 14, 23, 2, 30))
    assert hit2 is not None
    # 超出容差未命中
    miss = sample_loader.match_sample_by_window([info], datetime(2026, 12, 14, 23, 30, 0))
    assert miss is None


def test_dir_name_timestamp_fallback(tmp_path):
    sample = make_sample(tmp_path / "incident_20261216_132117", with_label=False)
    info = sample_loader.validate_sample(sample)
    hit = sample_loader.match_sample_by_window([info], datetime(2026, 12, 16, 13, 21, 17))
    assert hit is not None and hit.name == "incident_20261216_132117"


def test_validate_does_not_expose_label_content(tmp_path):
    sample = make_sample(tmp_path / "exp_1", label={
        "inject_time": "2026-12-14T23:00:25+08:00",
        "recover_time": "2026-12-14T23:01:48+08:00",
        "root_cause_service": "secret-service",
        "root_cause_type": "cpu",
    })
    info = sample_loader.validate_sample(sample)
    assert info.complete
    assert "secret-service" not in repr(info)
