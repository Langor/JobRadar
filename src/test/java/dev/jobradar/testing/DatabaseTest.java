package dev.jobradar.testing;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The application context against the shared test Postgres. Every database test uses this and nothing else
 * that changes the context — no properties, no dynamic property sources — so all of them hit one cached
 * context and one container. A test that needs other settings builds its objects by hand instead.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest
@Import(TestDatabase.class)
public @interface DatabaseTest {}
