package com.example.platform.admin;

import com.example.platform.agent.AgentModule;
import com.example.platform.product.ProductModule;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication(scanBasePackages = {"com.example.platform.admin", "com.example.platform.framework"})
@Import({AgentModule.class, ProductModule.class})
public class AdminApplication {

    public static void main(String[] args) {
        SpringApplication.run(AdminApplication.class, args);
    }
}
