package com.example.platform.infrastructure;

import java.util.Map;
import org.springframework.boot.autoconfigure.AutoConfigurationImportFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

/** Gate client creation and independent repository scans. Boot handles dependent beans. */
public final class InfrastructureImportFilter implements AutoConfigurationImportFilter, EnvironmentAware {
    private static final Map<String, String> FEATURES = Map.of(
            "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration", "mysql",
            "org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration", "mysql",
            "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration", "redis",
            "org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchRepositoriesAutoConfiguration", "elasticsearch",
            "org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchReactiveRepositoriesAutoConfiguration", "elasticsearch",
            "org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchRestClientAutoConfiguration", "elasticsearch",
            "org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchClientAutoConfiguration", "elasticsearch");
    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public boolean[] match(String[] candidates, AutoConfigurationMetadata metadata) {
        boolean[] matches = new boolean[candidates.length];
        for (int i = 0; i < candidates.length; i++) {
            String profile = candidates[i] == null ? null : FEATURES.get(candidates[i]);
            matches[i] = profile == null || environment.matchesProfiles(profile);
        }
        return matches;
    }
}
