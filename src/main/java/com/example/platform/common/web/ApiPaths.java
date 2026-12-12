package com.example.platform.common.web;

/** Shared prefix expression for Spring MVC and security mappings. */
public final class ApiPaths {
    public static final String ROOT = "${platform.api.prefix:/api}";

    private ApiPaths() {}
}
