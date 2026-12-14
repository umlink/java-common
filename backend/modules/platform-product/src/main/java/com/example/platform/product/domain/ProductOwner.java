package com.example.platform.product.domain;

/** Identity established by the caller's authentication mechanism. */
public record ProductOwner(String issuer, String subject) {}
