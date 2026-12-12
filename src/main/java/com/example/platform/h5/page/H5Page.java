package com.example.platform.h5.page;

import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.view.RedirectView;

@Controller
@Profile("chat & h5-auth")
@ConditionalOnResource(resources = "classpath:/static/chat/index.html")
public class H5Page {
    private static final String ROOT = "/chat";
    private static final String ENTRY = ROOT + "/";
    private static final String ASSETS = ROOT + "/assets/**";

    @GetMapping(ROOT)
    public RedirectView canonical() {
        return new RedirectView(ENTRY, true);
    }

    @GetMapping(ENTRY)
    public ResponseEntity<Resource> entry() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.TEXT_HTML)
                .body(new ClassPathResource("static/chat/index.html"));
    }

    @Bean
    @Order(5)
    SecurityFilterChain h5PageSecurity(HttpSecurity http, BearerErrorHandler errors) {
        return ApiSecurityConfig.stateless(http, errors).securityMatcher(ROOT, ENTRY, ASSETS)
                .authorizeHttpRequests(r -> r.requestMatchers(HttpMethod.GET, ROOT, ENTRY, ASSETS).permitAll()
                        .requestMatchers(HttpMethod.HEAD, ROOT, ENTRY, ASSETS).permitAll()
                        .anyRequest().denyAll()).build();
    }
}
