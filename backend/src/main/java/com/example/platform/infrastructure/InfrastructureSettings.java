package com.example.platform.infrastructure;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.platform.infrastructure.storage.ObjectStorage;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.util.StringUtils;

@AutoConfiguration
public class InfrastructureSettings {
    /** Validate explicit deployment settings before the client factories create any connections. */
    @Bean
    static BeanFactoryPostProcessor validateInfrastructure(Environment environment) {
        return factory -> {
            Binder binder = Binder.get(environment);
            if (environment.matchesProfiles("mysql")) {
                require(binder, "spring.datasource.url");
                requireBean(factory, "mysql", DataSource.class);
            }
            if (environment.matchesProfiles("redis")) {
                require(binder, "spring.data.redis.url", "spring.data.redis.host",
                        "spring.data.redis.cluster.nodes", "spring.data.redis.sentinel.nodes");
                requireBean(factory, "redis", RedisConnectionFactory.class);
            }
            if (environment.matchesProfiles("elasticsearch")) {
                require(binder, "spring.elasticsearch.uris");
                requireBean(factory, "elasticsearch", ElasticsearchClient.class);
            }
            if (binder.bind("platform.storage.enabled", Boolean.class).orElse(false)) {
                requireBean(factory, "platform.storage.enabled", ObjectStorage.class);
            }
        };
    }

    private static void requireBean(ConfigurableListableBeanFactory factory, String feature, Class<?> type) {
        // Check definitions, including application replacements, without initializing clients.
        if (factory.getBeanNamesForType(type, true, false).length == 0) {
            throw new IllegalStateException(feature + " requires a bean of type " + type.getName());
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
