package com.example.platform.modules.catalog.web.admin;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.stereotype.Service;

/** Negative architecture fixtures, excluded from component scanning. */
@TestComponent
@Service
public class InvalidWebService {
    @Service
    @Retention(RetentionPolicy.RUNTIME)
    @interface UseCase {}

    @TestComponent
    @UseCase
    public static class Composed {}
}
