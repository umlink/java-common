package com.example.platform.common.web;

/** Wire-level errors. Feature-specific catalogs may implement this contract in their web layer. */
public interface ErrorCode {
    String code();
    int status();
    String message();
}
