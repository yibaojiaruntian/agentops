from agentops_agent.context import SYSTEM_PROMPT, build_messages


def test_system_prompt_states_stop_condition_and_verdict_enum():
    # 必须告诉模型：证据够就停止调工具直接输出 JSON（否则会一路调工具到轮数上限）
    assert '不要调用工具' in SYSTEM_PROMPT or '直接输出' in SYSTEM_PROMPT
    for word in ('likely', 'possible', 'unlikely', 'abstain'):
        assert word in SYSTEM_PROMPT, word
    for word in ('strong', 'moderate', 'weak'):
        assert word in SYSTEM_PROMPT, word


def test_system_prompt_contains_sop_and_submit_tool():
    assert 'SOP' in SYSTEM_PROMPT or '诊断流程' in SYSTEM_PROMPT
    assert 'submit_conclusion' in SYSTEM_PROMPT
    assert '至少预留 1 轮' in SYSTEM_PROMPT or '预留 1 轮' in SYSTEM_PROMPT
    assert '连续 3' in SYSTEM_PROMPT and '连续 5' in SYSTEM_PROMPT


def test_system_prompt_requires_window_baseline_and_container_memory_evidence():
    # CPU/内存类故障必须看窗口峰值、跨服务相对基线与容器 shmem，不能只看绝对阈值或查询当刻状态
    for token in ('cpuWindowPeakPercent', 'cpuRelativeRatio', 'containerMemoryPeakMb',
                  'containerShmemPeakMb', 'not_obtained'):
        assert token in SYSTEM_PROMPT, token
    assert '相对基线' in SYSTEM_PROMPT or '相对倍数' in SYSTEM_PROMPT
    assert '0.85' in SYSTEM_PROMPT
    assert 'JVM' in SYSTEM_PROMPT


def test_user_message_says_output_json_when_ready():
    msgs = build_messages({'title': 't', 'service_name': 's'}, [])
    user = msgs[1]['content']
    assert 'JSON' in user
    assert '工具' in user
