package com.ecut.agentops.connector;

import com.ecut.agentops.model.Connector;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/**
 * 骨架适配器装配：服务状态与部署历史尚未接入真实源，
 * 以独立适配器注册进注册表，返回 mock=true 的占位结构。
 */
@Configuration
public class SkeletonAdaptersConfig {

    @Bean
    public SkeletonConnectorAdapter serviceStateConnectorAdapter() {
        return new SkeletonConnectorAdapter("service-state", "ServiceState",
                Connector.CATEGORY_MONITORING, "服务状态",
                "查询服务健康、重启次数与资源占用的骨架适配器（未接入真实源，返回 Mock 占位）",
                Set.of(Query.CAP_SERVICE_STATE));
    }

    @Bean
    public SkeletonConnectorAdapter deployHistoryConnectorAdapter() {
        return new SkeletonConnectorAdapter("deploy-history", "DeployHistory",
                Connector.CATEGORY_CODE, "部署历史",
                "查询服务部署与配置变更的骨架适配器（未接入真实源，返回 Mock 占位）",
                Set.of(Query.CAP_DEPLOY_HISTORY));
    }

    /** 告警源查询骨架（未接入真实告警源，返回 mock=true 占位告警）。 */
    @Bean
    public SkeletonConnectorAdapter alertSourceConnectorAdapter() {
        return new SkeletonConnectorAdapter("alert-source", "AlertSource",
                Connector.CATEGORY_INCIDENT, "告警源查询",
                "查询活动告警与告警规则的骨架适配器（未接入真实告警源，返回 Mock 占位）",
                Set.of(Query.CAP_ALERTS));
    }

    /** 拓扑/服务目录查询骨架（未接入真实拓扑源，返回 mock=true 空拓扑）。 */
    @Bean
    public SkeletonConnectorAdapter serviceCatalogConnectorAdapter() {
        return new SkeletonConnectorAdapter("service-catalog", "ServiceCatalog",
                Connector.CATEGORY_MONITORING, "拓扑与服务目录",
                "查询外部拓扑与服务目录的骨架适配器（未接入真实拓扑源，返回 Mock 占位）",
                Set.of(Query.CAP_TOPOLOGY));
    }
}
