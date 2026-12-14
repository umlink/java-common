package com.example.platform;

import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.SpringBootContextLoader;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.web.context.support.StandardServletEnvironment;

public final class IsolatedTestContextLoader extends SpringBootContextLoader {
    @Override
    protected ConfigurableEnvironment getEnvironment() {
        var environment = new StandardServletEnvironment();
        isolate(environment);
        return environment;
    }

    /** Context runners load config directly without calling SpringBootContextLoader. */
    public static void loadConfig(ConfigurableApplicationContext context) {
        isolate(context.getEnvironment());
        new ConfigDataApplicationContextInitializer().initialize(context);
    }

    public static void isolate(ConfigurableEnvironment environment) {
        // Exclude deployment overrides before Boot reads imports or binds separate Hikari and Flyway targets.
        var sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        TestPropertyValues.of("spring.config.location=classpath:/").applyTo(environment);
    }
}
