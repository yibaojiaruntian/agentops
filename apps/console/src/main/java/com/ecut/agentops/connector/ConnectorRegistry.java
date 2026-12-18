package com.ecut.agentops.connector;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 连接器注册表：按类型/提供方/能力检索适配器。
 */
@Component
public class ConnectorRegistry {

    private final Map<String, ConnectorAdapter> byType = new LinkedHashMap<>();

    /** 注册适配器；同类型后注册者覆盖前者。 */
    public void register(ConnectorAdapter adapter) {
        byType.put(adapter.type(), adapter);
    }

    public List<ConnectorAdapter> all() {
        return new ArrayList<>(byType.values());
    }

    /** 按类型查找，找不到返回空列表。 */
    public List<ConnectorAdapter> findByType(String type) {
        ConnectorAdapter a = byType.get(type);
        return a == null ? List.of() : List.of(a);
    }

    public ConnectorAdapter findOne(String type) {
        return byType.get(type);
    }

    /** 按提供方查找。 */
    public List<ConnectorAdapter> findByProvider(String provider) {
        return byType.values().stream()
                .filter(a -> a.provider().equalsIgnoreCase(provider))
                .toList();
    }

    /** 按能力检索，返回全部匹配项。 */
    public List<ConnectorAdapter> findByCapability(String capability) {
        return byType.values().stream()
                .filter(a -> a.capabilities().contains(capability))
                .toList();
    }

    /** 按类别检索。 */
    public List<ConnectorAdapter> findByCategory(String category) {
        return byType.values().stream()
                .filter(a -> a.category().equalsIgnoreCase(category))
                .toList();
    }

    public int size() {
        return byType.size();
    }

    public Set<String> types() {
        return byType.keySet();
    }
}
