package com.example.platform.h5;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

@SpringBootApplication(scanBasePackages = {"com.example.platform.h5", "com.example.platform.framework"})
public class H5Application {
    public static void main(String[] args) {
        SpringApplication.run(H5Application.class, args);
    }

    @Bean
    @ConditionalOnMissingClass("com.example.platform.infrastructure.InfrastructureSettings")
    static BeanFactoryPostProcessor requireInstalledMiddleware(Environment environment) {
        return factory -> {
            if (environment.matchesProfiles("mysql", "redis", "elasticsearch")
                    || environment.getProperty("platform.storage.enabled", Boolean.class, false)) {
                throw new IllegalStateException("Missing middleware dependency. Build with the matching -Ph5-<client> or -Ph5-middleware");
            }
        };
    }
}
