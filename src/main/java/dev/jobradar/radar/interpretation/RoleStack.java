package dev.jobradar.radar.interpretation;

/**
 * The main technology stack of a role. {@code JVM} means Java and Kotlin; a Scala-first role is its own stack,
 * because a profile that wants Java does not want it, although both run on the JVM. Mirrors radar.attribute.
 */
public enum RoleStack {
    JVM,
    SCALA,
    DOTNET,
    CPP,
    PYTHON,
    JAVASCRIPT,
    GO,
    PHP,
    RUBY,
    OTHER,
    UNKNOWN
}
