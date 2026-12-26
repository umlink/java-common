package com.example.platform.infrastructure;

import java.util.List;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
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
                if (!ClassUtils.isPresent("com.mysql.cj.jdbc.Driver", factory.getBeanClassLoader())) {
                    throw new IllegalStateException("Missing dependency for mysql: MySQL Connector/J");
                }
                requireBean(factory, "mysql", "javax.sql.DataSource");
                require(binder, "spring.datasource.url");
            }
            if (environment.matchesProfiles("redis")) {
                requireBean(factory, "redis", "org.springframework.data.redis.connection.RedisConnectionFactory");
                require(binder, "spring.data.redis.url", "spring.data.redis.host",
                        "spring.data.redis.cluster.nodes", "spring.data.redis.sentinel.nodes");
            }
            if (environment.matchesProfiles("elasticsearch")) {
                requireBean(factory, "elasticsearch", "co.elastic.clients.elasticsearch.ElasticsearchClient");
                require(binder, "spring.elasticsearch.uris");
            }
            if (environment.getProperty("platform.storage.enabled", Boolean.class, false)) {
                requireBean(factory, "storage", "com.example.platform.infrastructure.storage.ObjectStorage");
            }
        };
    }

    private static void requireBean(ConfigurableListableBeanFactory factory, String feature, String type) {
        try {
            Class<?> client = ClassUtils.forName(type, factory.getBeanClassLoader());
            // Check registered types without instantiating clients or connecting to their endpoints.
            if (factory.getBeanNamesForType(client, true, false).length == 0) {
                throw new IllegalStateException("No bean configured for " + feature + ": " + type);
            }
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException("Missing dependency for " + feature + ": " + type, ex);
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
