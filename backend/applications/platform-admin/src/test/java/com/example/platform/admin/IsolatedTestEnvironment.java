package com.example.platform.admin;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;

/** Keep inherited JVM overrides out of Boot before it loads JSON and external configuration. */
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class IsolatedTestEnvironment implements EnvironmentPostProcessor,
        ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        isolate(environment);
    }

    // ApplicationContextRunner creates the context directly, without running Boot's post-processors.
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        isolate(context.getEnvironment());
    }

    private static void isolate(ConfigurableEnvironment environment) {
        var sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    }
}
