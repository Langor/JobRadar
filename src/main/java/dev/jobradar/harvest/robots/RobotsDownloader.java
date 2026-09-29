package dev.jobradar.harvest.robots;

import java.net.URI;

/**
 * Fetches a robots.txt. Declared here and implemented in {@code harvest.fetch}, because only that package may
 * reach the network (invariant 1), while the rules themselves need none.
 */
@FunctionalInterface
public interface RobotsDownloader {

    RobotsDownload download(URI robotsFile);
}
