import json

from agentops_agent.tool_registry import TOOLS, execute, get_schemas, tool


def test_schema_shape():
    schemas = get_schemas()
    assert schemas, '应至少注册了一个工具'
    for s in schemas:
        assert s['type'] == 'function'
        fn = s['function']
        assert fn['name'] and fn['description']
        assert fn['parameters']['type'] == 'object'
        assert isinstance(fn['parameters']['properties'], dict)


def test_registered_tools_present():
    names = {s['function']['name'] for s in get_schemas()}
    assert {'query_metrics', 'query_logs', 'get_service_state', 'get_trace',
            'get_deploy_history'} <= names


def test_execute_unknown_tool_returns_available_list():
    out = execute('no_such_tool', {})
    assert 'Error' in out
    assert 'query_metrics' in out


def test_execute_never_raises():
    @tool('boom', '测试用：必定抛异常', {'type': 'object', 'properties': {}, 'required': []})
    def boom():
        raise RuntimeError('kaboom')

    out = execute('boom', {})
    assert 'Error' in out and 'kaboom' in out
    TOOLS.pop('boom', None)


def test_execute_truncates_long_output():
    @tool('verbose', '测试用：返回超长文本', {'type': 'object', 'properties': {}, 'required': []})
    def verbose():
        return 'x' * (20000)

    out = execute('verbose', {})
    assert len(out) < 9000
    assert '截断' in out
    TOOLS.pop('verbose', None)


def test_execute_non_dict_args_rejected():
    out = execute('query_metrics', ['not', 'a', 'dict'])
    assert 'Error' in out


def test_mock_tools_declare_mock_flag():
    for name in ('get_service_state', 'get_trace', 'get_deploy_history'):
        out = execute(name, {'service': 'product-service'})
        payload = json.loads(out)
        assert payload.get('mock') is True, (name, payload)
