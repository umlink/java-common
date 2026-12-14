package com.example.platform.modules.catalog.web.admin;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** A normal application route, visible only to the docs contract test. */
@TestComponent
@RestController
public class CatalogFixture {
    @GetMapping("/api/test-catalog/admin/items")
    public String items() {
        return "catalog";
    }
}
