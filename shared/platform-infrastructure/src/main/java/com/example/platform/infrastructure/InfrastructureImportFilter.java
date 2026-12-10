package com.example.platform.infrastructure;

import java.util.Arrays;
import java.util.Map;
import org.springframework.boot.autoconfigure.AutoConfigurationImportFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;

/** Gate Boot's own clients and health contributors before they can use localhost defaults. */
public final class InfrastructureImportFilter implements AutoConfigurationImportFilter, EnvironmentAware {
    private static final Map<String, String> FEATURES = Map.of(
            "org.springframework.boot.jdbc.autoconfigure.", "mysql",
            "org.springframework.boot.flyway.autoconfigure.", "mysql",
            "org.springframework.boot.data.redis.autoconfigure.", "redis",
            "org.springframework.boot.elasticsearch.autoconfigure.", "elasticsearch",
            "org.springframework.boot.data.elasticsearch.autoconfigure.", "elasticsearch");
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
