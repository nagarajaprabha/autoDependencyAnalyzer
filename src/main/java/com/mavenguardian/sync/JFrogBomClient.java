package com.mavenguardian.sync;

import com.mavenguardian.config.JFrogConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;

/**
 * Publishes and fetches Guardian BOM (dependency-management POM) files
 * to/from a JFrog Artifactory repository.
 *
 * BOMs are stored using standard Maven repository layout:
 *
 *   {repoKey}/{groupId-as-path}/{artifactId}/{version}/{artifactId}-{version}.pom
 *
 * This client is deliberately separate from {@link JFrogSyncClient}, which
 * only resolves managed versions — this one performs the read/write
 * operations needed to manage the BOM artifacts themselves (e.g. from a
 * Jenkins pipeline that migrates a repo and publishes the resulting BOM).
 * @author Nagaraja
 */
public class JFrogBomClient implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(JFrogBomClient.class);

    private final JFrogConfig config;
    private final HttpClient  http;

    public JFrogBomClient(JFrogConfig config) {
        this.config = config;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(config.connectTimeoutSec()))
                .build();
    }

    // ── Public API ────────────────────────────────────────────────────

    /**
     * Uploads (deploys) a local BOM POM file to the configured Artifactory
     * repository under the given Maven coordinates.
     */
    public BomCoordinates publish(Path bomFile, String groupId, String artifactId, String version)
            throws BomException {

        if (!Files.isReadable(bomFile)) {
            throw new BomException("Cannot read BOM file: " + bomFile);
        }

        String url = artifactUrl(groupId, artifactId, version);
        try {
            byte[] content = Files.readAllBytes(bomFile);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .headers(authHeaders())
                    .header("Content-Type", "application/xml")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(content))
                    .timeout(Duration.ofSeconds(config.readTimeoutSec()))
                    .build();

            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() / 100 != 2) {
                throw new BomException("Publish failed — HTTP " + resp.statusCode() + ": "
                        + truncate(resp.body()));
            }

            log.info("Published BOM {}:{}:{} → {}", groupId, artifactId, version, url);
            return new BomCoordinates(groupId, artifactId, version, url);

        } catch (IOException | InterruptedException e) {
            throw new BomException("Failed to publish BOM " + groupId + ":" + artifactId + ":" + version
                    + " — " + e.getMessage(), e);
        }
    }

    /**
     * Downloads a BOM POM file from the configured Artifactory repository
     * to a local destination path.
     */
    public Path fetch(String groupId, String artifactId, String version, Path destination)
            throws BomException {

        String url = artifactUrl(groupId, artifactId, version);
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .headers(authHeaders())
                    .GET()
                    .timeout(Duration.ofSeconds(config.readTimeoutSec()))
                    .build();

            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() == 404) {
                throw new BomException("BOM not found in JFrog: " + groupId + ":" + artifactId + ":" + version);
            }
            if (resp.statusCode() != 200) {
                throw new BomException("Fetch failed — HTTP " + resp.statusCode());
            }

            if (destination.getParent() != null) {
                Files.createDirectories(destination.getParent());
            }
            Files.write(destination, resp.body());

            log.info("Fetched BOM {}:{}:{} → {}", groupId, artifactId, version, destination);
            return destination;

        } catch (IOException | InterruptedException e) {
            throw new BomException("Failed to fetch BOM " + groupId + ":" + artifactId + ":" + version
                    + " — " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        // HttpClient (Java 17) has no resources requiring explicit release
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private String artifactUrl(String groupId, String artifactId, String version) {
        return config.url() + "/" + config.repoKey() + "/" + remotePath(groupId, artifactId, version);
    }

    /** Builds the Maven-layout path of a BOM artifact within its repository. */
    static String remotePath(String groupId, String artifactId, String version) {
        return groupId.replace('.', '/') + "/" + artifactId + "/" + version
                + "/" + artifactId + "-" + version + ".pom";
    }

    private String[] authHeaders() {
        if (config.hasAccessToken()) {
            return new String[]{"Authorization", "Bearer " + config.accessToken()};
        }
        if (config.hasApiKey()) {
            return new String[]{"X-JFrog-Art-Api", config.apiKey()};
        }
        if (config.hasBasicAuth()) {
            String credentials = Base64.getEncoder().encodeToString(
                    (config.username() + ":" + config.password()).getBytes());
            return new String[]{"Authorization", "Basic " + credentials};
        }
        throw new IllegalStateException("No auth configured");
    }

    private String truncate(String body) {
        return body == null ? "" : body.substring(0, Math.min(200, body.length()));
    }

    // ── Result / exception types ──────────────────────────────────────

    public record BomCoordinates(String groupId, String artifactId, String version, String url) {}

    public static class BomException extends Exception {
        public BomException(String msg)              { super(msg); }
        public BomException(String msg, Throwable c) { super(msg, c); }
    }
}
