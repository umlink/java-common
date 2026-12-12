package com.example.platform.h5.page;

import com.example.platform.framework.security.ApiSecurityConfig;
import com.example.platform.framework.security.BearerErrorHandler;
import com.example.platform.h5.controller.ChatRoutes;
import com.example.platform.user.config.UserRoutes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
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
    private final byte[] index;

    public H5Page(@Value(ChatRoutes.ROOT) String chat, @Value(UserRoutes.H5) String auth) throws IOException {
        // Both routes are constrained to literal, same-origin path segments by their security configurations.
        String html = new ClassPathResource("static/chat/index.html").getContentAsString(StandardCharsets.UTF_8);
        index = html.replace("data-h5-routes", "data-chat-api=\"" + chat + "\" data-auth-api=\"" + auth + "\"")
                .getBytes(StandardCharsets.UTF_8);
    }

    @GetMapping(ROOT)
    public RedirectView canonical() {
        return new RedirectView(ENTRY, true);
    }

    @GetMapping(ENTRY)
    public ResponseEntity<byte[]> entry() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.TEXT_HTML)
                .body(index);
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
