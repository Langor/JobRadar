package dev.jobradar.testing;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The throwaway search engine behind the search and market tests, started by the first of them that asks and shared
 * by the rest. It is no part of the shared application context: a test builds what it tests by hand around this
 * client, so no other test starts a search engine, or needs one (ADR-0012).
 */
public final class SearchEngine {

    private static ElasticsearchContainer container;
    private static ElasticsearchClient client;

    private SearchEngine() {}

    public static synchronized ElasticsearchClient client() {
        if (client == null) {
            // The image compose.yaml runs, under the name Testcontainers knows it by; half the heap of the local
            // stack is plenty for a handful of documents.
            ElasticsearchContainer started = new ElasticsearchContainer(DockerImageName.parse("elasticsearch:9.5.3")
                            .asCompatibleSubstituteFor("docker.elastic.co/elasticsearch/elasticsearch"))
                    .withEnv("xpack.security.enabled", "false")
                    .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m");
            started.start();
            container = started;
            client = ElasticsearchClient.of(transport -> transport.host("http://" + container.getHttpHostAddress()));
        }
        return client;
    }
}
