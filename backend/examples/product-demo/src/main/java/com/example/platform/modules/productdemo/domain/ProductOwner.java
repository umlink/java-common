package com.example.platform.modules.productdemo.domain;

/** Identity established by the caller's authentication mechanism. */
public record ProductOwner(String issuer, String subject) {}
