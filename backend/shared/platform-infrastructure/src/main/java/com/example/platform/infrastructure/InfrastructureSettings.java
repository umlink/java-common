package com.example.platform.infrastructure;

import java.util.List;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

@AutoConfiguration
public class InfrastructureSettings {
    /** Validate explicit deployment settings before the client factories create any connections. */
    @Bean
    static BeanFactoryPostProcessor validateInfrastructureEndpoints(Environment environment) {
        return factory -> {
            Binder binder = Binder.get(environment);
            if (environment.matchesProfiles("mysql")) {
                requireClient("mysql", "com.mysql.cj.jdbc.Driver");
                requireClient("mysql", "org.springframework.jdbc.datasource.DataSourceUtils");
                require(binder, "spring.datasource.url");
            }
            if (environment.matchesProfiles("redis")) {
                requireClient("redis", "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration");
                requireClient("redis", "io.lettuce.core.RedisClient");
                require(binder, "spring.data.redis.url", "spring.data.redis.host",
                        "spring.data.redis.cluster.nodes", "spring.data.redis.sentinel.nodes");
            }
            if (environment.matchesProfiles("elasticsearch")) {
                requireClient("elasticsearch", "org.springframework.boot.elasticsearch.autoconfigure.ElasticsearchClientAutoConfiguration");
                requireClient("elasticsearch", "co.elastic.clients.elasticsearch.ElasticsearchClient");
                require(binder, "spring.elasticsearch.uris");
            }
            if (environment.getProperty("platform.storage.enabled", Boolean.class, false)) {
                requireClient("storage", "com.example.platform.infrastructure.storage.ObjectStorage");
            }
        };
    }

    private static void requireClient(String feature, String type) {
        if (!ClassUtils.isPresent(type, ClassUtils.getDefaultClassLoader())) {
            throw new IllegalStateException("Missing dependency for " + feature + ": " + type);
        }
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
