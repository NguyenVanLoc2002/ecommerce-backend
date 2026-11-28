package com.locnguyen.ecommerce.architecture;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThat;

class ModularArchitectureTest {
    private static final String ROOT = "com.locnguyen.ecommerce.";
    private static final String DOMAINS = ROOT + "domains.";
    private static final Set<String> INTERNAL = Set.of(
            "repository", "entity", "impl", "controller", "mapper", "specification", "internal");
    private static final Pattern SQL_STATEMENT = Pattern.compile(
            "\"(?:\"\")?\\s*(?:select\\s+[^\";]{1,600}\\sfrom\\s|insert\\s+into\\s"
                    + "|update\\s+[\\w.]+(?:\\s+\\w+)?\\s+set\\s|delete\\s+from\\s|with\\s+\\w+\\s+as\\s*\\()",
            Pattern.CASE_INSENSITIVE);
    private static final JavaClasses PRODUCTION = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT.substring(0, ROOT.length() - 1));

    @Test
    void controllersStayInHttpPackagesAndDelegate() {
        classes().that().areAnnotatedWith(RestController.class).or().areAnnotatedWith(Controller.class)
                .should().resideInAPackage("..controller..").check(PRODUCTION);
        noClasses().that().resideInAPackage("..controller..").should().dependOnClassesThat()
                .resideInAnyPackage("..repository..", "..service.impl..").check(PRODUCTION);
        noClasses().that().resideInAPackage("..controller..").should().beAnnotatedWith(Transactional.class)
                .check(PRODUCTION);
        noMethods().that().areDeclaredInClassesThat().resideInAPackage("..controller..")
                .should().beAnnotatedWith(Transactional.class).check(PRODUCTION);
    }

    @Test
    void repositoriesAndServicesKeepTheirDependencyDirection() {
        classes().that().areAnnotatedWith(Repository.class).should().resideInAPackage("..repository..")
                .check(PRODUCTION);
        noClasses().that().resideInAPackage("..repository..").should().dependOnClassesThat()
                .resideInAnyPackage("..controller..", "..service..").check(PRODUCTION);
        classes().that().resideInAPackage(DOMAINS + ".").and().areAnnotatedWith(Service.class)
                .should().resideInAnyPackage("..service..", "..checkout..").check(PRODUCTION);
    }

    @Test
    void persistenceApisAreRestrictedToDataAccess() {
        noClasses().that().resideOutsideOfPackages("..repository..", "..specification..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework.jdbc..", "java.sql..", "javax.sql..",
                        "jakarta.persistence.criteria..").check(PRODUCTION);
        for (String api : List.of("jakarta.persistence.EntityManager", "jakarta.persistence.PersistenceContext",
                "jakarta.persistence.Query", "jakarta.persistence.TypedQuery",
                "org.hibernate.Session", "org.hibernate.SessionFactory",
                "org.springframework.data.jpa.repository.Query", "org.springframework.data.repository.CrudRepository")) {
            noClasses().that().resideOutsideOfPackages("..repository..").should()
                    .dependOnClassesThat().haveFullyQualifiedName(api).check(PRODUCTION);
        }
    }

    @Test
    void sqlLiteralsBelongToDataAccess() throws IOException {
        var misplaced = new TreeSet<String>();
        try (var sources = Files.walk(Path.of("src/main/java/com/locnguyen/ecommerce"))) {
            for (Path source : sources.filter(file -> file.toString().endsWith(".java")).toList()) {
                String path = source.toString().replace('\\', '/');
                if (path.contains("/repository/") || path.contains("/specification/")) {
                    continue;
                }
                if (SQL_STATEMENT.matcher(Files.readString(source)).find()) {
                    misplaced.add(path);
                }
            }
        }
        assertThat(misplaced).as("SQL statement literals outside data access").isEmpty();
    }

    @Test
    void moduleDependenciesAndLegacyInternalAccessMatchTheReviewedBaseline() throws IOException {
        var edges = new TreeSet<String>();
        var internalAccess = new TreeSet<String>();
        var graph = new HashMap<String, Set<String>>();
        for (var origin : PRODUCTION) {
            for (var dependency : origin.getDirectDependenciesFromSelf()) {
                var target = dependency.getTargetClass();
                String sourceModule = owner(origin.getPackageName());
                String targetModule = owner(target.getPackageName());
                if (sourceModule.isEmpty() || targetModule.isEmpty() || sourceModule.equals(targetModule)) {
                    continue;
                }
                if (domain(origin.getPackageName()) && domain(target.getPackageName())) {
                    edges.add(sourceModule + " -> " + targetModule);
                    graph.computeIfAbsent(sourceModule, ignored -> new TreeSet<>()).add(targetModule);
                }
                if (domain(target.getPackageName()) && isInternal(target.getPackageName())) {
                    internalAccess.add(classPair(dependency));
                }
            }
        }

        var cyclicEdges = new TreeSet<String>();
        graph.forEach((from, targets) -> targets.forEach(to -> {
            if (reaches(graph, to, from)) {
                cyclicEdges.add(from + " -> " + to);
            }
        }));
        checkBaseline("module-dependencies.txt", edges);
        checkBaseline("cycle-dependencies.txt", cyclicEdges);
        checkBaseline("internal-dependencies.txt", internalAccess);
    }

    private static String owner(String packageName) {
        if (domain(packageName)) {
            return packageName.substring(DOMAINS.length()).split("\\.", 2)[0];
        }
        if (packageName.startsWith(ROOT + "common")) {
            return "common";
        }
        if (packageName.startsWith(ROOT + "infrastructure")) {
            return "infrastructure";
        }
        return "";
    }

    private static boolean domain(String packageName) {
        return packageName.startsWith(DOMAINS);
    }

    private static boolean isInternal(String packageName) {
        var parts = packageName.substring(DOMAINS.length()).split("\\.");
        for (int i = 1; i < parts.length; i++) {
            if (INTERNAL.contains(parts[i])) {
                return true;
            }
        }
        return false;
    }

    private static String classPair(Dependency dependency) {
        return dependency.getOriginClass().getName().substring(ROOT.length()) + " -> "
                + dependency.getTargetClass().getName().substring(ROOT.length());
    }

    private static boolean reaches(Map<String, Set<String>> graph, String start, String end) {
        var visited = new HashSet<String>();
        var pending = new ArrayDeque<String>();
        pending.add(start);
        while (!pending.isEmpty()) {
            String node = pending.removeFirst();
            if (node.equals(end)) {
                return true;
            }
            if (visited.add(node)) {
                pending.addAll(graph.getOrDefault(node, Set.of()));
            }
        }
        return false;
    }

    private static void checkBaseline(String filename, Set<String> actual) throws IOException {
        Path baseline = Path.of("src/test/resources/architecture", filename);
        assertThat(actual).as(filename).containsExactlyElementsOf(Files.readAllLines(baseline));
    }
}
