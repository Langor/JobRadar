package dev.jobradar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import dev.jobradar.testing.DatabaseTest;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAttributeSource;
import org.springframework.util.ClassUtils;

/**
 * Spring's declared transactions fail quietly in three ways, and this checks the main code for each (ADR-0023
 * addendum of 2026-09-30):
 *
 * <ul>
 *   <li>a transaction is opened only for a call that reaches a bean through its proxy, so a final, private or
 *       static method, or a class nobody proxies, simply runs without one;
 *   <li>a method that ends with a checked exception commits what it wrote, unless its declaration names that
 *       exception for rollback;
 *   <li>a proxy is built without running a constructor, and a final method is one it cannot hand on to the real
 *       object, so it runs against the proxy's own empty fields.
 * </ul>
 */
@DatabaseTest
class TransactionDeclarationsTest {

    private static final JavaClasses MAIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("dev.jobradar");

    @Autowired
    private ApplicationContext context;

    @Autowired
    private TransactionAttributeSource attributes;

    @Test
    void everyDeclaredTransactionIsOneSpringOpensAndRollsBack() {
        List<String> declaring = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        for (JavaClass type : MAIN) {
            if (declaresTransactions(type)) {
                declaring.add(type.getSimpleName());
                violations.addAll(violationsOf(type));
            }
        }

        assertThat(declaring)
                .as("classes the scan found declaring transactions, so it cannot pass by finding nothing")
                .contains("ConfigurationImport", "CompanyImport", "IntentImport", "Intake", "FetchAttempts");
        assertThat(violations)
                .as("transactions Spring would skip or commit without a word")
                .isEmpty();
    }

    @Test
    void noProxiedBeanHasAFinalMethod() {
        List<String> proxied = new ArrayList<>();
        List<String> violations = new ArrayList<>();
        for (JavaClass type : MAIN) {
            if (type.isInterface() || type.isEnum() || type.isRecord() || type.isAnnotation()) {
                continue;
            }
            Class<?> reflected = type.reflect();
            for (Object bean : context.getBeansOfType(reflected, false, false).values()) {
                if (AopUtils.isCglibProxy(bean) && ClassUtils.getUserClass(bean) == reflected) {
                    proxied.add(type.getSimpleName());
                    violations.addAll(finalMethodsOf(reflected));
                }
            }
        }

        assertThat(proxied)
                .as("beans the scan found proxied, so it cannot pass by finding nothing")
                .contains("ConfigurationImport", "Intake");
        assertThat(violations)
                .as("methods a proxy would run on its own empty fields")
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

    @Test
    void reportsACheckedExceptionTheTransactionWouldCommitOn() {
        JavaClass type = new ClassFileImporter().importClass(CheckedExceptions.class);

        assertThat(violationsOf(type))
                .anySatisfy(violation -> assertThat(violation).contains("commitsOnIt would commit on IOException"))
                .noneSatisfy(violation -> assertThat(violation).contains("rollsBackOnIt"));
    }

    @Test
    void reportsAFinalMethodAProxyWouldRunOnItsEmptyFields() {
        assertThat(finalMethodsOf(FinalHelper.class))
                .singleElement()
                .asString()
                .contains("FinalHelper.describe is final");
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
        for (Method method : methodsInTransactions(reflected)) {
            violations.addAll(uncoveredCheckedExceptions(reflected, method));
        }
        return violations;
    }

    /** The methods a declaration covers: every one it annotates, and all of them when it annotates the class. */
    private static List<Method> methodsInTransactions(Class<?> type) {
        boolean wholeClass = type.isAnnotationPresent(Transactional.class);
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> !method.isSynthetic() && !Modifier.isStatic(method.getModifiers()))
                .filter(method -> wholeClass || method.isAnnotationPresent(Transactional.class))
                .toList();
    }

    private static List<String> uncoveredCheckedExceptions(Class<?> type, Method method) {
        Transactional declaration = AnnotatedElementUtils.findMergedAnnotation(method, Transactional.class);
        if (declaration == null) {
            declaration = AnnotatedElementUtils.findMergedAnnotation(type, Transactional.class);
        }
        List<Class<? extends Throwable>> rollbackFor =
                declaration == null ? List.of() : List.of(declaration.rollbackFor());
        List<String> uncovered = new ArrayList<>();
        for (Class<?> thrown : method.getExceptionTypes()) {
            boolean checked = !RuntimeException.class.isAssignableFrom(thrown) && !Error.class.isAssignableFrom(thrown);
            if (checked && rollbackFor.stream().noneMatch(rule -> rule.isAssignableFrom(thrown))) {
                uncovered.add(type.getSimpleName() + "." + method.getName() + " would commit on "
                        + thrown.getSimpleName() + ": name it in rollbackFor");
            }
        }
        return uncovered;
    }

    private static List<String> finalMethodsOf(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
                .filter(method -> !method.isSynthetic() && !method.isBridge())
                .filter(method -> {
                    int modifiers = method.getModifiers();
                    return Modifier.isFinal(modifiers)
                            && !Modifier.isPrivate(modifiers)
                            && !Modifier.isStatic(modifiers);
                })
                .map(method -> type.getSimpleName() + "." + method.getName()
                        + " is final, so a proxy would run it against its own empty fields")
                .toList();
    }

    static class FinalMethodOutsideTheContext {

        @Transactional
        public final void work() {}

        @Transactional
        private void hidden() {}
    }

    static class CheckedExceptions {

        @Transactional
        public void commitsOnIt() throws IOException {}

        @Transactional(rollbackFor = IOException.class)
        public void rollsBackOnIt() throws IOException {}
    }

    static class FinalHelper {

        private final String name = "helper";

        public final String describe() {
            return name;
        }

        private String hiddenName() {
            return name;
        }

        static String label() {
            return "label";
        }
    }
}
