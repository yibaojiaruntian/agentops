package com.ecut.agentops.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import javax.sql.DataSource;

/**
 * 数据源：按 ProjectConfig 的 mysql.* 构造 Hikari 连接池。
 * 凭据来自 template + user.project.json 的合并结果，不写入 application.yml。
 * test profile 下由 Spring Boot 按 application-test.yml 自动装配 H2。
 */
@Configuration
@Profile("!test")
public class DataSourceConfig {

    @Bean
    @ConditionalOnMissingBean(DataSource.class)
    public DataSource dataSource(ProjectConfig config) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl("jdbc:mysql://" + config.mysqlHost() + ":" + config.mysqlPort()
                + "/" + config.mysqlDatabase()
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
                + "&useSSL=false&allowPublicKeyRetrieval=true");
        ds.setUsername(config.mysqlUsername());
        ds.setPassword(config.mysqlPassword());
        ds.setMaximumPoolSize(5);
        ds.setMinimumIdle(1);
        ds.setConnectionTimeout(3000);
        ds.setPoolName("agentops-hikari");
        return ds;
    }
}
