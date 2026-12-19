from agentops_agent.context import (
    LEAK_WORDS,
    SYSTEM_PROMPT,
    build_messages,
    check_no_leak,
    external_context_text,
)


def test_own_system_prompt_is_not_flagged():
    # 系统提示词本来就要写出输出契约的字段名（root_cause_service），不能被当成泄漏
    assert 'root_cause_service' in SYSTEM_PROMPT
    # 自检只扫外部上下文（事故/告警/工具观察），不扫我们自己写的提示词
    assert check_no_leak(SYSTEM_PROMPT) == []


def test_leak_words_are_about_experiment_labels_not_contract_names():
    # 泄漏词表是实验标签口径：文件、注入参数、故障脚本名；输出契约字段名不算
    assert check_no_leak('label.json 里写着 0.70 核') != []
    assert check_no_leak('intensity=0.7 fault=cpu') != []
    assert 'root_cause_service' not in check_no_leak('{"root_cause_service": "x"}')


def test_build_messages_context_passes_leak_check():
    msgs = build_messages(
        {'title': '商品服务 p95 延迟超阈值', 'service_name': 'product-service'},
        [{'alert_name': 'http_p95', 'service': 'product-service'}],
    )
    assert check_no_leak(external_context_text(msgs)) == []


def test_external_context_includes_tool_observations():
    msgs = build_messages({'title': 't', 'service_name': 's'}, [])
    msgs.append({'role': 'tool', 'tool_call_id': 'c1', 'content': 'label.json 泄漏了'})
    assert 'label.json' in external_context_text(msgs)
    assert check_no_leak(external_context_text(msgs)) != []


def test_leak_table_still_has_experiment_words():
    assert 'label.json' in LEAK_WORDS
    assert '注入故障' in LEAK_WORDS
