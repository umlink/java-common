package com.example.platform.infrastructure.examples;

import com.mysql.cj.conf.ConnectionUrl;
import com.mysql.cj.conf.ConnectionUrlParser;
import com.mysql.cj.exceptions.CJException;
import com.zaxxer.hikari.HikariDataSource;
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

/** Only packaged with the examples. Validate before either the pool or Flyway can open a connection. */
@Configuration(proxyBeanMethods = false)
@Profile({"agent", "product-demo", "transaction-demo"})
public class ExampleDatabaseConfig {
    @Bean
    static BeanFactoryPostProcessor validateExampleDatabase(Environment environment) {
        return factory -> {
            var binder = Binder.get(environment);
            String datasource = binder.bind("spring.datasource.url", String.class).orElse(null);
            boolean demo = environment.matchesProfiles("product-demo", "transaction-demo");
            // Existing Agent-only deployments may use a Spring datasource instead of AGENT_DB_URL.
            String required = demo ? environment.getProperty("DEMO_DB_URL")
                    : environment.getProperty("AGENT_DB_URL", datasource);
            if (!StringUtils.hasText(required) || !required.equals(datasource)) {
                throw new IllegalStateException("spring.datasource.url must match "
                        + (demo ? "DEMO_DB_URL" : "AGENT_DB_URL"));
            }
            requireDatabasePath(required);
            String hikari = HikariDataSource.class.getName();
            if (!hikari.equals(binder.bind("spring.datasource.type", String.class).orElse(hikari))) {
                throw new IllegalStateException("spring.datasource.type must use HikariCP for the examples");
            }
            for (String key : new String[]{"spring.datasource.hikari.jdbc-url", "spring.flyway.url"}) {
                if (!required.equals(binder.bind(key, String.class).orElse(required))) {
                    throw new IllegalStateException(key + " must match the example database URL");
                }
            }
            rejectAlternativeTargets(environment);
        };
    }

    /** Connector/J can select another database through dbName or individual failover host options. */
    public static void requireDatabasePath(String url) {
        try {
            String path = ConnectionUrlParser.parseConnectionString(url).getPath();
            var connection = ConnectionUrl.getConnectionUrlInstance(url, null);
            if (StringUtils.hasText(path) && connection.getHostsList().stream()
                    .allMatch(host -> path.equals(host.getDatabase()))) {
                return;
            }
        } catch (IllegalArgumentException | CJException ex) {
            // Driver exception messages can contain the full URL and credentials.
            throw new IllegalArgumentException("Invalid example MySQL URL");
        }
        throw new IllegalArgumentException("Every MySQL target must use the database named in the URL path");
    }

    private static void rejectAlternativeTargets(Environment environment) {
        for (String key : new String[]{"spring.datasource.jndi-name", "spring.datasource.hikari.data-source-class-name",
                "spring.datasource.hikari.data-source-jndi", "spring.datasource.hikari.data-source-properties",
                "spring.datasource.hikari.catalog", "spring.datasource.hikari.schema",
                "spring.datasource.hikari.connection-init-sql", "spring.flyway.jdbc-properties",
                "spring.flyway.default-schema", "spring.flyway.schemas", "spring.flyway.init-sqls"}) {
            var name = ConfigurationPropertyName.of(key);
            for (var source : ConfigurationPropertySources.get(environment)) {
                if (source.getConfigurationProperty(name) != null
                        || source.containsDescendantOf(name) == ConfigurationPropertyState.PRESENT) {
                    throw new IllegalStateException(key + " cannot override the example database");
                }
            }
        }
    }
}
