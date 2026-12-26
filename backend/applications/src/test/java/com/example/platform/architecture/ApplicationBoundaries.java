package com.example.platform.architecture;

import com.example.platform.common.web.ApiResponse;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpEntity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

/** Each application runs these rules against its own production classpath. */
public abstract class ApplicationBoundaries {
    private final String application;
    private final String otherApplication;
    protected final List<Class<?>> businessModules;

    protected ApplicationBoundaries(Class<?> entryPoint, String otherApplication) {
        this.application = entryPoint.getPackageName();
        this.otherApplication = "com.example.platform." + otherApplication;
        this.businessModules = importedBusinessModules();
    }

    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .withImportOption(location -> !location.contains("/test-classes/"))
            .importPackages("com.example.platform");

    @Test
    protected void sharedModulesOnlyDependOnSharedCodeWithinTheProject() {
        var sharedPackages = resideInAnyPackage("com.example.platform.common..",
                "com.example.platform.framework..", "com.example.platform.infrastructure..");
        classes().that(sharedPackages).should().onlyDependOnClassesThat(
                sharedPackages.or(resideOutsideOfPackage("com.example.platform..")))
                .check(PRODUCTION);
    }

    @Test
    protected void commonContractsAreIndependentOfSpring() {
        noClasses().that().resideInAPackage("com.example.platform.common..")
                .should().dependOnClassesThat().resideInAPackage("org.springframework..")
                .check(PRODUCTION);
    }

    @Test
    protected void onlyStorageAdapterDependsOnAwsSdk() {
        noClasses().that().resideOutsideOfPackage("com.example.platform.infrastructure.storage.s3..")
                .should().dependOnClassesThat().resideInAPackage("software.amazon.awssdk..")
                .check(PRODUCTION);
    }

    @Test
    protected void businessModulesDoNotDependOnApplications() {
        noClasses().that().resideOutsideOfPackages("com.example.platform.admin..", "com.example.platform.h5..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.example.platform.admin..", "com.example.platform.h5..")
                .check(PRODUCTION);
    }

    @Test
    protected void domainUsesOnlyDomainAndJavaTypes() {
        classes().that().resideInAPackage("..domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "..domain..")
                .allowEmptyShould(businessModules.isEmpty()).check(PRODUCTION);
    }

    @Test
    protected void topLevelPackagesAreAcyclic() {
        slices().matching("com.example.platform.(*)..").should().beFreeOfCycles().check(PRODUCTION);
    }

    @Test
    protected void applicationsAreIndependent() {
        noClasses().that().resideInAPackage(application + "..")
                .should().dependOnClassesThat().resideInAPackage(otherApplication + "..")
                .check(PRODUCTION);
    }

    private List<Class<?>> importedBusinessModules() {
        return PRODUCTION.that(resideInAnyPackage(application + "..").and(annotatedWith(Import.class)))
                .stream().flatMap(type -> Stream.of(type.reflect().getDeclaredAnnotation(Import.class).value()))
                .filter(type -> businessPackage(type.getPackageName()))
                .distinct().toList();
    }

    private static boolean businessPackage(String name) {
        String root = "com.example.platform.";
        if (!name.startsWith(root)) {
            return false;
        }
        String module = name.substring(root.length());
        return !module.contains(".") && !List.of("admin", "h5", "common", "framework", "infrastructure").contains(module);
    }

    @Test
    protected void architectureChecksIncludeEveryInstalledMapperModule() {
        var installed = PRODUCTION.stream()
                .filter(type -> type.isAnnotatedWith("org.mybatis.spring.annotation.MapperScan"))
                .<Class<?>>map(type -> type.reflect()).toList();
        assertThat(businessModules).containsAll(installed);
    }

    @Test
    protected void businessModulesRespectBoundaries() {
        for (var module : businessModules) {
            businessModulesMayOnlyUseAnotherModulesPublicApi(module);
            if (PRODUCTION.get(module).isAnnotatedWith("org.mybatis.spring.annotation.MapperScan")) {
                onlyTheOwningModuleCanUseItsPersistence(module);
            }
        }
    }

    private void onlyTheOwningModuleCanUseItsPersistence(Class<?> module) {
        String root = module.getPackageName();
        classes().that().resideInAPackage(root + "..mapper..")
                .should().onlyHaveDependentClassesThat(resideInAnyPackage(root + "..mapper..", root + "..service..")
                        .or(equivalentTo(module)))
                .check(PRODUCTION);
    }

    private void businessModulesMayOnlyUseAnotherModulesPublicApi(Class<?> module) {
        String root = module.getPackageName();
        classes().that().resideInAPackage(root + "..")
                .should().onlyDependOnClassesThat(resideOutsideOfPackage("com.example.platform..")
                        .or(resideInAnyPackage(root + "..", "com.example.platform.*.api..",
                                "com.example.platform.common..", "com.example.platform.infrastructure..")))
                .check(PRODUCTION);
    }

    @Test
    protected void mappersDoNotCallBackIntoUseCases() {
        noClasses().that().resideInAPackage("com.example.platform..mapper..")
                .should().dependOnClassesThat().resideInAPackage("com.example.platform..service..")
                .allowEmptyShould(businessModules.isEmpty()).check(PRODUCTION);
    }

    @Test
    protected void applicationControllersAndSecurityConfigurationsStayInsideTheirFeature() {
        classes().that().resideInAPackage(application + "..")
                .and().areMetaAnnotatedWith(Controller.class)
                .should().resideInAPackage(application + ".*..controller")
                .allowEmptyShould(businessModules.isEmpty()).check(PRODUCTION);
        methods().that().areDeclaredInClassesThat().resideInAPackage(application + "..")
                .and().haveRawReturnType(SecurityFilterChain.class)
                .should().beDeclaredInClassesThat().resideInAPackage(application + "..security")
                .allowEmptyShould(businessModules.isEmpty()).check(PRODUCTION);
    }

    @Test
    protected void jsonEndpointsUseTheirOwnRequestAndResponsePackages() {
        var controllers = PRODUCTION.that(resideInAnyPackage(application + "..")
                .and(annotatedWith(RestController.class)));
        if (!businessModules.isEmpty()) {
            assertThat(controllers).isNotEmpty();
        }
        for (var controller : controllers) {
            String feature = controller.getPackageName().replaceFirst("\\.controller$", "");
            for (Method method : controller.reflect().getDeclaredMethods()) {
                if (!AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)) {
                    continue;
                }
                var data = ResolvableType.forMethodReturnType(method);
                if (HttpEntity.class.isAssignableFrom(data.toClass())) {
                    data = data.as(HttpEntity.class).getGeneric(0);
                }
                if (data.resolve() == ApiResponse.class) {
                    checkJsonPayloads(method, feature, data.getGeneric(0));
                }
            }
        }
    }

    private static void checkJsonPayloads(Method method, String feature, ResolvableType result) {
        for (Parameter parameter : method.getParameters()) {
            if (parameter.isAnnotationPresent(RequestBody.class)) {
                checkDto(ResolvableType.forType(parameter.getParameterizedType()), feature + ".dto.request");
            }
        }
        checkDto(result, feature + ".dto.response");
    }

    protected static void checkDto(ResolvableType type, String expectedPackage) {
        if (type.isArray()) {
            checkDto(type.getComponentType(), expectedPackage);
            return;
        }
        Class<?> payload = type.toClass();
        if (payload.getPackageName().startsWith("com.example.platform.")) {
            assertThat(payload.getPackageName() + ".").as("HTTP payload %s", payload)
                    .startsWith(expectedPackage + ".");
        }
        for (var argument : type.getGenerics()) {
            checkDto(argument, expectedPackage);
        }
    }

    @Test
    protected void httpDtosAreIndependentOfControllersSecurityAndServices() {
        noClasses().that().resideInAnyPackage(application + "..dto.request..",
                        application + "..dto.response..")
                .should().dependOnClassesThat().resideInAnyPackage("..controller..", "..security..", "..service..")
                .allowEmptyShould(businessModules.isEmpty()).check(PRODUCTION);
    }

    @Test
    protected void httpEntryPointsDoNotDependOnPersistenceTypes() {
        noClasses().that().resideInAnyPackage("com.example.platform.admin..", "com.example.platform.h5..")
                .and().resideOutsideOfPackages("com.example.platform.admin.config..", "com.example.platform.h5.config..")
                .or().areMetaAnnotatedWith(Controller.class)
                .should().dependOnClassesThat(resideInAnyPackage(
                        "com.example.platform..mapper..", "com.baomidou.mybatisplus..")
                        .or(annotatedWith("com.baomidou.mybatisplus.annotation.TableName")))
                .check(PRODUCTION);
    }

    @Test
    protected void servicesAreIndependentOfHttpEntryPoints() {
        noClasses().that().resideInAPackage("..service..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "com.example.platform.admin..", "com.example.platform.h5..",
                        "jakarta.servlet..", "org.springframework.web..", "org.springframework.http..")
                .allowEmptyShould(businessModules.isEmpty()).check(PRODUCTION);
    }
}
