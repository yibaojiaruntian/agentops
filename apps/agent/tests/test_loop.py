import json

from agentops_agent.loop import run_loop

SYSTEM = {'role': 'system', 'content': 's'}
USER = {'role': 'user', 'content': 'u'}


class _Msg:
    def __init__(self, content=None, tool_calls=None):
        self.content = content
        self.tool_calls = tool_calls

    def model_dump(self, exclude_none=True):
        out = {'role': 'assistant', 'content': self.content}
        if self.tool_calls:
            out['tool_calls'] = [tc.model_dump() for tc in self.tool_calls]
        return out


class _Func:
    def __init__(self, name, arguments):
        self.name = name
        self.arguments = arguments

    def model_dump(self):
        return {'name': self.name, 'arguments': self.arguments}


class _ToolCall:
    def __init__(self, id, name, arguments):
        self.id = id
        self.type = 'function'
        self.function = _Func(name, arguments)

    def model_dump(self):
        return {'id': self.id, 'type': self.type,
                'function': self.function.model_dump()}


def _usage(prompt=100, completion=50):
    return {'prompt_tokens': prompt, 'completion_tokens': completion,
            'prompt_cache_hit_tokens': 0, 'prompt_cache_miss_tokens': prompt}


class FakeClient:
    def __init__(self, responses):
        self.responses = list(responses)
        self.calls = 0
        self.tools_passed = []
        self.last_messages = []

    def chat(self, messages, tools=None, temperature=0.0, max_tokens=2000):
        self.calls += 1
        self.tools_passed.append(tools)
        self.last_messages.append(messages[-1].get('content') if messages else '')
        return self.responses[min(self.calls, len(self.responses)) - 1]


def _final(text):
    return {'message': _Msg(content=text), 'usage': _usage(),
            'model_reported': 'fake'}


def _tool_round():
    call = _ToolCall('c1', 'get_service_state', json.dumps({'service': 'x'}))
    msg = _Msg(content=None, tool_calls=[call])
    return {'message': msg, 'usage': _usage(), 'model_reported': 'fake'}


def _budget_breaker():
    return {'message': _Msg(content=FINAL_JSON),
            'usage': _usage(prompt=10**6, completion=10**6),
            'model_reported': 'fake'}


FINAL_JSON = json.dumps({
    'verdict': 'likely', 'confidence': 'moderate',
    'root_cause_service': 'product-service', 'fault_type': 'cpu',
    'evidence': [], 'ruled_out': [], 'not_obtained': [],
    'explanation': '基于观察的推理', 'next_steps': ['扩容'],
})


def _run(client, **kw):
    opts = {'max_rounds': 5, 'max_budget': 0.08,
            'base_url': 'https://api.deepseek.com'}
    opts.update(kw)
    return run_loop(client, [SYSTEM, USER], 'product-service', **opts)


def test_one_shot_conclusion():
    result = _run(FakeClient([_final(FINAL_JSON)]))
    assert result['report']['verdict'] == 'likely'
    assert result['steps'] == []
    assert result['rounds'] == 0


def test_tool_round_then_conclusion():
    client = FakeClient([_tool_round(), _final(FINAL_JSON)])
    result = _run(client)
    assert result['report']['verdict'] == 'likely'
    assert len(result['steps']) == 1
    assert result['steps'][0]['tool'] == 'get_service_state'
    assert result['rounds'] == 1


def test_max_rounds_degrades_to_abstain():
    result = _run(FakeClient([_tool_round()] * 10), max_rounds=2)
    assert result['report']['verdict'] == 'abstain'
    assert '轮数' in result['report']['explanation']


def test_budget_exceeded_stops():
    result = _run(FakeClient([_budget_breaker()]), max_budget=0.001)
    assert result['report']['verdict'] == 'abstain'
    assert '预算' in result['report']['explanation']


def test_unknown_tool_does_not_crash():
    call = _ToolCall('c1', 'no_such_tool', '{}')
    bad = {'message': _Msg(content=None, tool_calls=[call]),
           'usage': _usage(), 'model_reported': 'fake'}
    result = _run(FakeClient([bad, _final(FINAL_JSON)]))
    assert result['report']['verdict'] == 'likely'


def test_contract_failure_degrades():
    result = _run(FakeClient([_final('not json at all')]))
    assert result['report']['verdict'] == 'abstain'


def test_cost_accumulates_from_usage():
    result = _run(FakeClient([_final(FINAL_JSON)]))
    assert result['cost'] > 0
    assert result['model'] == 'fake'


def _submit_round(args):
    call = _ToolCall('s1', 'submit_conclusion', json.dumps(args))
    msg = _Msg(content=None, tool_calls=[call])
    return {'message': msg, 'usage': _usage(), 'model_reported': 'fake'}


def test_submit_conclusion_valid_finishes():
    args = {
        'verdict': 'likely', 'confidence': 'moderate',
        'root_cause_service': 'gateway-service', 'fault_type': 'network',
        'evidence': [{'source': 'prometheus', 'locator': 'p95', 'observation': '822ms'}],
        'ruled_out': [], 'not_obtained': [], 'explanation': '网络延迟', 'next_steps': [],
    }
    client = FakeClient([_submit_round(args), _final(FINAL_JSON)])
    result = _run(client)
    assert result['report']['verdict'] == 'likely'
    assert result['report']['root_cause_service'] == 'gateway-service'
    assert client.calls == 1


def test_submit_conclusion_invalid_retries_then_falls_back():
    bad = {'confidence': 'moderate', 'explanation': '缺 verdict'}
    client = FakeClient([_submit_round(bad)] * 5)
    result = _run(client)
    assert result['report']['verdict'] == 'abstain'
    assert '校验' in result['report']['explanation']
    assert client.calls == 3


def test_last_round_forces_no_tools():
    client = FakeClient([_tool_round(), _final(FINAL_JSON)])
    result = _run(client, max_rounds=2)
    assert result['report']['verdict'] == 'likely'
    assert client.tools_passed[0] is not None
    assert client.tools_passed[-1] is None


def test_consecutive_empty_or_error_soft_and_hard_reminders():
    client = FakeClient([_tool_round()] * 5 + [_final(FINAL_JSON)])
    result = _run(client, max_rounds=10)
    assert result['report']['verdict'] == 'likely'
    # 第 4 次调用前已注入连续 3 轮软提醒；第 6 次为硬提醒后的强制提交轮
    assert any('连续 3 轮' in str(m) for m in client.last_messages[3:5])
    assert client.tools_passed[5] is None
    assert any('连续 5 轮' in str(m) for m in client.last_messages)


def test_abstain_report_salvages_ledger_evidence():
    client = FakeClient([_tool_round(), _final('not json'), _final('not json'),
                         _final('not json')])
    result = _run(client, max_rounds=2)
    report = result['report']
    assert report['verdict'] == 'abstain'
    assert report['evidence']
    assert report['evidence'][0]['source'] == 'tool:get_service_state'
    assert '轮数' in report['explanation']
