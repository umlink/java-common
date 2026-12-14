package com.example.platform.infrastructure;

import java.util.Arrays;
import java.util.Map;
import org.springframework.boot.autoconfigure.AutoConfigurationImportFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;
import org.springframework.boot.data.elasticsearch.autoconfigure.DataElasticsearchAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchClientAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

/** Gate Boot's own clients and health contributors before they can use localhost defaults. */
public final class InfrastructureImportFilter implements AutoConfigurationImportFilter, EnvironmentAware {
    private static final Map<String, String> FEATURES = Map.of(
            DataSourceAutoConfiguration.class.getPackageName() + ".", "mysql",
            FlywayAutoConfiguration.class.getPackageName() + ".", "mysql",
            DataRedisAutoConfiguration.class.getPackageName() + ".", "redis",
            ElasticsearchClientAutoConfiguration.class.getPackageName() + ".", "elasticsearch",
            DataElasticsearchAutoConfiguration.class.getPackageName() + ".", "elasticsearch");
    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public boolean[] match(String[] candidates, AutoConfigurationMetadata metadata) {
        boolean[] matches = new boolean[candidates.length];
        Arrays.fill(matches, true);
        for (var feature : FEATURES.entrySet()) {
            if (environment.matchesProfiles(feature.getValue())) {
                continue;
            }
            for (int i = 0; i < candidates.length; i++) {
                if (candidates[i] != null && candidates[i].startsWith(feature.getKey())) {
                    matches[i] = false;
                }
            }
        }
        return matches;
    }
}
