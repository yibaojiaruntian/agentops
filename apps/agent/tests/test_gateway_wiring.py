from agentops_agent import diagnose_api
from agentops_agent.tools import ConsoleGateway, set_gateway


def test_gateway_is_set_for_task_run():
    set_gateway(None)
    import agentops_agent.tools as tools_mod

    try:
        diagnose_api._ensure_gateway({'server': {'consoleBaseUrl': 'http://127.0.0.1:8088'}}, 42)
        assert tools_mod._gateway is not None
        assert isinstance(tools_mod._gateway, ConsoleGateway)
        assert tools_mod._gateway.incident_id == 42
    finally:
        set_gateway(None)


def test_gateway_defaults_when_absent():
    set_gateway(None)
    try:
        diagnose_api._ensure_gateway({})
        import agentops_agent.tools as tools_mod

        assert tools_mod._gateway is not None
    finally:
        set_gateway(None)
