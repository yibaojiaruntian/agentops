from agentops_agent.contract import (
    ALLOWED_CONFIDENCE,
    ALLOWED_FAULT_TYPES,
    ALLOWED_VERDICTS,
    validate_and_normalize,
)


def _good():
    return {
        'verdict': 'likely',
        'confidence': 'moderate',
        'root_cause_service': 'product-service',
        'fault_type': 'cpu',
        'evidence': [
            {'source': 'traces.json', 'locator': 'loc-1', 'observation': 'obs-1'},
        ],
        'ruled_out': [{'item': '慢 SQL', 'basis': 'p99 无抬升'}],
        'not_obtained': ['未采集 CPU 配额'],
        'explanation': '推理说明',
        'next_steps': ['扩容 product-service'],
    }


def test_valid_output_passes_unchanged():
    parsed, errors = validate_and_normalize(_good())
    assert errors == []
    assert parsed['verdict'] == 'likely'
    assert parsed['confidence'] == 'moderate'
    assert parsed['root_cause_service'] == 'product-service'
    assert parsed['fault_type'] == 'cpu'
    assert parsed['evidence'][0]['source'] == 'traces.json'


def test_unknown_verdict_falls_back_to_abstain():
    bad = _good()
    bad['verdict'] = 'confirmed'
    parsed, errors = validate_and_normalize(bad)
    assert parsed['verdict'] == 'abstain'
    assert any('verdict' in e for e in errors)


def test_unknown_confidence_falls_back_to_weak():
    bad = _good()
    bad['confidence'] = 'very-strong'
    parsed, errors = validate_and_normalize(bad)
    assert parsed['confidence'] == 'weak'
    assert any('confidence' in e for e in errors)


def test_missing_optional_fields_are_filled():
    minimal = {'verdict': 'likely', 'confidence': 'strong', 'explanation': 'x'}
    parsed, errors = validate_and_normalize(minimal)
    assert parsed['evidence'] == []
    assert parsed['ruled_out'] == []
    assert parsed['not_obtained'] == []
    assert parsed['next_steps'] == []
    assert errors == []


def test_missing_explanation_is_error():
    bad = {'verdict': 'likely', 'confidence': 'strong'}
    parsed, errors = validate_and_normalize(bad)
    assert any('explanation' in e for e in errors)
    assert parsed['verdict'] == 'abstain'


def test_evidence_item_missing_fields_is_error():
    bad = _good()
    bad['evidence'] = [{'source': 'traces.json'}]
    parsed, errors = validate_and_normalize(bad)
    assert any('evidence' in e for e in errors)
    assert parsed['verdict'] == 'abstain'


def test_unknown_fault_type_is_error():
    bad = _good()
    bad['fault_type'] = 'quantum_flux'
    parsed, errors = validate_and_normalize(bad)
    assert any('fault_type' in e for e in errors)
    assert parsed['verdict'] == 'abstain'


def test_legacy_fault_type_aliases_map_to_published_set():
    # 规格 8.3 的旧口径（oomkilled / net_loss 等）归到 M2.5 已发布口径
    for legacy, canonical in [('oomkilled', 'memory'), ('net_loss', 'network'),
                              ('net_delay', 'network'), ('mem', 'memory'),
                              ('mq_block', 'mq')]:
        good = _good()
        good['fault_type'] = legacy
        parsed, errors = validate_and_normalize(good)
        assert errors == [], (legacy, errors)
        assert parsed['fault_type'] == canonical


def test_allowed_sets_match_published_contract():
    assert ALLOWED_VERDICTS == {'likely', 'possible', 'unlikely', 'abstain'}
    assert ALLOWED_CONFIDENCE == {'strong', 'moderate', 'weak'}
    assert ALLOWED_FAULT_TYPES == {
        'cpu', 'memory', 'network', 'mq', 'slow_sql', 'disk', 'exception'}


def test_raw_fault_type_preserved_before_alias_mapping():
    good = _good()
    good['fault_type'] = 'net_delay'
    parsed, errors = validate_and_normalize(good)
    assert errors == []
    assert parsed['fault_type'] == 'network'
    assert parsed['raw_fault_type'] == 'net_delay'


def test_raw_fault_type_kept_on_contract_failure():
    bad = _good()
    bad['fault_type'] = 'quantum_flux'
    parsed, errors = validate_and_normalize(bad)
    assert parsed['verdict'] == 'abstain'
    assert parsed['raw_fault_type'] == 'quantum_flux'


def test_raw_fault_type_none_when_missing():
    minimal = {'verdict': 'abstain', 'confidence': 'weak', 'explanation': 'no type'}
    parsed, errors = validate_and_normalize(minimal)
    assert errors == []
    assert parsed['raw_fault_type'] is None


def test_propagation_path_normalized_and_defaults_empty():
    good = _good()
    good['propagation_path'] = [
        {'from': 'rabbitmq', 'to': 'order-service', 'extra': 'x'},
        {'from': 'order-service', 'to': 'gateway-service'},
    ]
    parsed, errors = validate_and_normalize(good)
    assert errors == []
    assert parsed['propagation_path'] == [
        {'from': 'rabbitmq', 'to': 'order-service'},
        {'from': 'order-service', 'to': 'gateway-service'},
    ]
    minimal = {'verdict': 'likely', 'confidence': 'strong', 'explanation': 'x'}
    parsed_min, errors_min = validate_and_normalize(minimal)
    assert errors_min == []
    assert parsed_min['propagation_path'] == []


def test_propagation_path_rejects_self_loop_and_malformed_hops():
    bad = _good()
    bad['propagation_path'] = [{'from': 'product-service', 'to': 'product-service'}]
    parsed, errors = validate_and_normalize(bad)
    assert any('propagation_path' in e for e in errors)
    assert parsed['verdict'] == 'abstain'

    bad = _good()
    bad['propagation_path'] = 'rabbitmq->order-service'
    parsed, errors = validate_and_normalize(bad)
    assert any('propagation_path' in e for e in errors)

    bad = _good()
    bad['propagation_path'] = [{'from': 'rabbitmq'}]
    parsed, errors = validate_and_normalize(bad)
    assert any('propagation_path' in e for e in errors)


def test_abstain_includes_empty_propagation_path():
    parsed, errors = validate_and_normalize(
        {'verdict': 'abstain', 'confidence': 'weak', 'explanation': 'no evidence'})
    assert errors == []
    assert parsed['propagation_path'] == []
