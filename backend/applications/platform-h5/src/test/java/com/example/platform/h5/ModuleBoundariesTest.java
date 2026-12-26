package com.example.platform.h5;

import com.example.platform.architecture.ApplicationBoundaries;
import com.example.platform.h5.mapper.InvalidMapper;
import com.example.platform.h5.service.Calculation;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.util.ResourceUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ModuleBoundariesTest extends ApplicationBoundaries {
    ModuleBoundariesTest() {
        super(H5Application.class, "admin");
    }

    @Test
    void aServiceNeedsNoMapperButAMapperCannotCallTheService() {
        var importer = new ClassFileImporter();
        checkMapperDependencies(importer.importClasses(Calculation.class));
        var invalid = importer.importClasses(InvalidMapper.class, Calculation.class);
        assertThrows(AssertionError.class, () -> checkMapperDependencies(invalid));
    }

    @Test
    void onlyImportedBusinessModulesMayContributeMigrations() throws IOException {
        var origins = businessModules.stream()
                .map(module -> module.getProtectionDomain().getCodeSource().getLocation().toExternalForm())
                .map(URI::create).toList();
        var resources = new PathMatchingResourcePatternResolver();
        for (var migration : resources.getResources("classpath*:db/migration/**/*.sql")) {
            assertThat(isFromModule(migration.getURL(), origins)).as("Unregistered migration %s", migration).isTrue();
        }
    }

    // A shared JAR owns its migrations even when its profile is off in this process.
    private static boolean isFromModule(URL migration, List<URI> origins) throws IOException {
        if (ResourceUtils.isJarURL(migration)) {
            return origins.contains(URI.create(ResourceUtils.extractArchiveURL(migration).toExternalForm()));
        }
        URI file = URI.create(migration.toExternalForm());
        return origins.stream().anyMatch(root -> !root.relativize(file).isAbsolute());
    }

    @Test
    void migrationOwnershipUsesTheArtifactNotTheDirectoryName() throws IOException {
        var script = URI.create("jar:file:/lib/shared.jar!/db/migration/agent/V1.sql").toURL();
        var classes = URI.create("file:/module/target/classes/");
        var expanded = classes.resolve("db/migration/agent/V1.sql").toURL();
        assertThat(isFromModule(script, List.of())).isFalse();
        assertThat(isFromModule(script, List.of(URI.create("file:/lib/shared.jar")))).isTrue();
        assertThat(isFromModule(expanded, List.of(classes))).isTrue();
        assertThat(isFromModule(expanded, List.of(URI.create("file:/other/target/classes/")))).isFalse();
    }
}
