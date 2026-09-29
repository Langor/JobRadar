package dev.jobradar.harvest.source;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;

/**
 * The unit of politeness and of failure (ADR-0013, ADR-0019): a host name in lower case, with the port only
 * when an address names one explicitly. {@code harvest.source.host} holds the same form, so a source's policy
 * is found by its host.
 */
public record Host(String name) {

    public Host {
        Objects.requireNonNull(name, "name");
        if (name.isBlank() || !name.equals(name.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("A host is a non-blank lower-case name, was '" + name + "'");
        }
    }

    public static Host of(URI address) {
        String host = address.getHost();
        if (host == null) {
            throw new IllegalArgumentException("Address has no host: " + address);
        }
        String name = host.toLowerCase(Locale.ROOT);
        return new Host(address.getPort() < 0 ? name : name + ":" + address.getPort());
    }

    @Override
    public String toString() {
        return name;
    }
}
