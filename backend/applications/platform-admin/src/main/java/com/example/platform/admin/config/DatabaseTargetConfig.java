package com.example.platform.admin.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.ConfigurationPropertyState;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

@Configuration(proxyBeanMethods = false)
@Profile("admin-business")
class DatabaseTargetConfig {
    /** A deployment pinned to one database must not route migrations or pooled connections elsewhere. */
    @Bean
    static BeanFactoryPostProcessor validateDatabaseTarget(Environment environment) {
        return factory -> {
            String required = environment.getProperty("admin.database.required-url");
            if (required == null) {
                return;
            }
            if (!StringUtils.hasText(required) || !required.equals(environment.getProperty("spring.datasource.url"))) {
                throw new IllegalStateException("spring.datasource.url must match admin.database.required-url");
            }
            Binder binder = Binder.get(environment);
            for (String key : new String[]{"spring.datasource.hikari.jdbc-url", "spring.flyway.url"}) {
                if (!required.equals(binder.bind(key, String.class).orElse(required))) {
                    throw new IllegalStateException(key + " must match admin.database.required-url");
                }
            }
            for (String key : new String[]{"spring.datasource.jndi-name", "spring.datasource.hikari.data-source-class-name",
                    "spring.datasource.hikari.data-source-j-n-d-i", "spring.datasource.hikari.data-source-properties",
                    "spring.datasource.hikari.catalog", "spring.datasource.hikari.schema",
                    "spring.datasource.hikari.connection-init-sql", "spring.flyway.jdbc-properties",
                    "spring.flyway.default-schema", "spring.flyway.schemas", "spring.flyway.init-sqls"}) {
                var name = ConfigurationPropertyName.of(key);
                for (var source : ConfigurationPropertySources.get(environment)) {
                    if (source.getConfigurationProperty(name) != null
                            || source.containsDescendantOf(name) == ConfigurationPropertyState.PRESENT) {
                        throw new IllegalStateException(key + " cannot override admin.database.required-url");
                    }
                }
            }
        };
    }
}
