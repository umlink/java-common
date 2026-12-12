package com.example.platform.infrastructure;

import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

@AutoConfiguration
public class InfrastructureSettings {
    /** Validate explicit deployment settings before the client factories create any connections. */
    @Bean
    static BeanFactoryPostProcessor validateInfrastructureEndpoints(Environment environment) {
        return factory -> {
            Binder binder = Binder.get(environment);
            if (environment.matchesProfiles("mysql")) {
                require(binder, "spring.datasource.url");
            }
            if (environment.matchesProfiles("redis")) {
                require(binder, "spring.data.redis.url", "spring.data.redis.host",
                        "spring.data.redis.cluster.nodes", "spring.data.redis.sentinel.nodes");
            }
            if (environment.matchesProfiles("elasticsearch")) {
                require(binder, "spring.elasticsearch.uris");
            }
        };
    }

    @Bean
    @Profile("agent | chat | h5-auth")
    FlywayConfigurationCustomizer moduleMigrations(Environment environment) {
        return configuration -> {
            var binder = Binder.get(environment);
            if (binder.bind("spring.flyway.locations", Bindable.listOf(String.class)).isBound()) {
                return;
            }
            var locations = new ArrayList<String>();
            if (environment.matchesProfiles("agent")) locations.add("classpath:db/migration/agent");
            if (environment.matchesProfiles("chat")) locations.add("classpath:db/migration/chat");
            if (environment.matchesProfiles("h5-auth")) locations.add("classpath:db/migration/user");
            configuration.locations(locations.toArray(String[]::new));
            // A shared history can contain migrations belonging to currently disabled modules.
            if (locations.size() < 3 && !binder.bind("spring.flyway.ignore-migration-patterns",
                    Bindable.listOf(String.class)).isBound()) {
                configuration.ignoreMigrationPatterns("*:missing", "*:future");
            }
        };
    }

    private static void require(Binder binder, String... keys) {
        for (String key : keys) {
            List<String> values = binder.bind(key, Bindable.listOf(String.class)).orElse(List.of());
            if (!values.isEmpty() && values.stream().allMatch(StringUtils::hasText)) {
                return;
            }
        }
        throw new IllegalStateException("Configure an explicit endpoint: " + String.join(" or ", keys));
    }
}
