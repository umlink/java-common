package com.example.platform.common.web;

/** Shared prefix expression for Spring MVC and security mappings. */
public final class ApiPaths {
    public static final String ROOT = "${platform.api.prefix:/api}";

    private ApiPaths() {}

    public static void requireLiteral(String root, String segment) {
        if (!root.matches("(/[a-z0-9-]+)+") || !segment.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("Use literal path segments for platform.api.prefix and platform.api.modules");
        }
    }
}
