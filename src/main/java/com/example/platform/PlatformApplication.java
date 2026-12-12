package com.example.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {
        "com.example.platform.admin", "com.example.platform.agent", "com.example.platform.framework",
        "com.example.platform.chat", "com.example.platform.h5", "com.example.platform.user"
})
public class PlatformApplication {

    public static void main(String[] args) {
        SpringApplication.run(PlatformApplication.class, args);
    }
}
