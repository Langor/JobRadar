package dev.jobradar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import dev.jobradar.testing.DatabaseTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAttributeSource;

/**
 * Spring opens a declared transaction only for a call that reaches a bean through its proxy, and it says nothing
 * when it cannot: a final, private or static method, or a class nobody proxies, simply runs without one. This finds
 * every declaration in the main code and checks that Spring will honour it (ADR-0023 addendum of 2026-09-30).
 */
@DatabaseTest
class TransactionDeclarationsTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private TransactionAttributeSource attributes;

    @Test
    void everyDeclaredTransactionIsOneSpringOpens() {
        List<String> declaring = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        for (JavaClass type : new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("dev.jobradar")) {
            if (declaresTransactions(type)) {
                declaring.add(type.getSimpleName());
                violations.addAll(violationsOf(type));
            }
        }

        assertThat(declaring)
                .as("classes the scan found declaring transactions, so it cannot pass by finding nothing")
                .contains("ConfigurationImport", "CompanyImport", "IntentImport", "Intake", "FetchAttempts");
        assertThat(violations)
                .as("transactions Spring would skip without a word")
                .isEmpty();
    }

    @Test
    void reportsAFinalMethodOnAClassThatIsNoBean() {
        JavaClass type = new ClassFileImporter().importClass(FinalMethodOutsideTheContext.class);

        assertThat(violationsOf(type))
                .anySatisfy(violation -> assertThat(violation).contains("work is final"))
                .anySatisfy(violation -> assertThat(violation).contains("is not a bean"));
    }

    @Test
    void reportsAPrivateMethod() {
        JavaClass type = new ClassFileImporter().importClass(FinalMethodOutsideTheContext.class);

        assertThat(violationsOf(type))
                .anySatisfy(violation -> assertThat(violation).contains("hidden is private"));
    }

    private static boolean declaresTransactions(JavaClass type) {
        return type.isAnnotatedWith(Transactional.class)
                || !transactionalMethods(type).isEmpty();
    }

    private static List<JavaMethod> transactionalMethods(JavaClass type) {
        return type.getMethods().stream()
                .filter(method -> method.isAnnotatedWith(Transactional.class))
                .toList();
    }

    private List<String> violationsOf(JavaClass type) {
        List<String> violations = new ArrayList<>();
        String name = type.getSimpleName();
        if (type.getModifiers().contains(JavaModifier.FINAL)) {
            violations.add(name + " is final, so Spring cannot proxy it");
        }
        List<JavaMethod> methods = transactionalMethods(type);
        for (JavaMethod method : methods) {
            for (JavaModifier modifier : List.of(JavaModifier.FINAL, JavaModifier.PRIVATE, JavaModifier.STATIC)) {
                if (method.getModifiers().contains(modifier)) {
                    violations.add(name + "." + method.getName() + " is "
                            + modifier.name().toLowerCase(Locale.ROOT) + ", so the proxy cannot intercept it");
                }
            }
        }
        Class<?> reflected = type.reflect();
        Map<String, ?> beans = context.getBeansOfType(reflected);
        if (beans.isEmpty()) {
            violations.add(name + " is not a bean, so nothing proxies it");
        }
        beans.forEach((bean, instance) -> {
            if (!AopUtils.isAopProxy(instance)) {
                violations.add("bean " + bean + " is not proxied");
            }
        });
        for (JavaMethod method : methods) {
            if (attributes.getTransactionAttribute(method.reflect(), reflected) == null) {
                violations.add("Spring reads no transaction on " + name + "." + method.getName());
            }
        }
        return violations;
    }

    static class FinalMethodOutsideTheContext {

        @Transactional
        public final void work() {}

        @Transactional
        private void hidden() {}
    }
}
