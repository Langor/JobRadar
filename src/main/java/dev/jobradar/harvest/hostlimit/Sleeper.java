package dev.jobradar.harvest.hostlimit;

import java.time.Duration;

/** Waiting, as a dependency, so a test can check the waits a policy asks for without spending them. */
@FunctionalInterface
public interface Sleeper {

    void sleep(Duration duration) throws InterruptedException;
}
