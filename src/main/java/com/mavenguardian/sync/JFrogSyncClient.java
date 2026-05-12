package com.mavenguardian.sync;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mavenguardian.config.JFrogConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

/**
 * Queries JFrog Artifactory to resolve the latest stable version
 * of every artifact tracked by Maven Guardian.
 *
 * Uses two Artifactory APIs:
 *
 *  1. AQL (Artifactory Query Language) — most efficient, returns the
 *     latest version matching a stability filter in a single request.
 *     Requires Artifactory Pro or above.
 *
 *  2. Storage REST API — fallback for OSS Artifactory. Lists all
 *     versions of each artifact and picks the newest stable one.
 *
 * Concurrency:
 *  Both paths resolve multiple artifacts in parallel using a bounded
 *  thread pool. Default parallelism = 8 threads.
 *
 * Stability filter:
 *  A version is considered STABLE if it contains none of:
 *    alpha, beta, rc, cr, m[0-9], snapshot, nightly, preview, ea
 *  (case-insensitive)
  * @author Nagaraja
 */
public class JFrogSyncClient implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(JFrogSyncClient.class);

    private static final int  DEFAULT_PARALLELISM = 8;
    private static final long RETRY_DELAY_MS      = 500;

    // Versions containing these strings are NOT stable
    private static final List<String> UNSTABLE_MARKERS = List.of(
            "alpha", "beta", "-rc", ".rc", "-cr", ".cr",
            "-m", ".m", "snapshot", "nightly", "preview", "-ea", ".ea"
    );

    private final JFrogConfig    config;
    private final HttpClient     http;
    private final ObjectMapper   mapper;
    private final ExecutorService pool;

    public JFrogSyncClient(JFrogConfig config) {
        this.config = config;
        this.mapper = new ObjectMapper();
        this.pool   = Executors.newFixedThreadPool(DEFAULT_PARALLELISM,
                r -> { Thread t = new Thread(r, "jfrog-sync"); t.setDaemon(true); return t; });

        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(config.connectTimeoutSec()))
                .executor(pool)
                .build();

        log.info("JFrog client initialised: {}", config.toRedactedString());
    }

    // ── Public API ───────────────────────────────────────────────────

    /**
     * Resolves the latest stable version for every artifact in the given map.
     *
     * @param artifacts  map of artifactId → groupId (from the knowledge base)
     * @return           map of artifactId → resolved latest stable version
     *                   (artifacts not found in JFrog retain their current version)
     */
    public Map<String, String> resolveLatestVersions(Map<String, String> artifacts)
            throws SyncException {

        log.info("Resolving {} artifacts from JFrog repo: {}",
                artifacts.size(), config.repoKey());

        // Try AQL first (faster, single round-trip per batch)
        try {
            Map<String, String> aqlResult = resolveViaAql(artifacts);
            log.info("AQL resolution complete: {}/{} artifacts resolved",
                    aqlResult.values().stream().filter(Objects::nonNull).count(),
                    artifacts.size());
            return aqlResult;
        } catch (AqlNotAvailableException e) {
            log.warn("AQL not available ({}), falling back to Storage API", e.getMessage());
            return resolveViaStorageApi(artifacts);
        }
    }

    // ── AQL path ─────────────────────────────────────────────────────

    /**
     * Uses Artifactory Query Language to find latest versions.
     *
     * Single AQL query per artifact, run in parallel.
     * AQL endpoint: POST /api/search/aql
     */
    private Map<String, String> resolveViaAql(Map<String, String> artifacts)
            throws SyncException, AqlNotAvailableException {

        List<CompletableFuture<Map.Entry<String, String>>> futures = artifacts.entrySet()
                .stream()
                .map(e -> CompletableFuture.supplyAsync(
                        () -> resolveOneViaAql(e.getValue(), e.getKey()),
                        pool))
                .collect(Collectors.toList());

        return collectResults(futures);
    }

    private Map.Entry<String, String> resolveOneViaAql(String groupId, String artifactId) {
        // AQL: find all pom files for this artifact, sorted descending by version
        String aql = """
                items.find({
                  "repo": "%s",
                  "path": {"$match": "%s/%s/*"},
                  "name": {"$match": "*.pom"}
                })
                .include("path", "name")
                .sort({"$desc": ["path"]})
                .limit(50)
                """.formatted(
                config.repoKey(),
                groupId.replace('.', '/'),
                artifactId);

        try {
            String body    = postAql(aql);
            AqlResponse resp = mapper.readValue(body, AqlResponse.class);

            return resp.results.stream()
                    .map(r -> extractVersionFromPath(r.path, artifactId))
                    .filter(Objects::nonNull)
                    .filter(this::isStable)
                    .findFirst()
                    .map(v -> Map.entry(artifactId, v))
                    .orElseGet(() -> {
                        log.debug("No stable version found via AQL for {}:{}", groupId, artifactId);
                        return Map.entry(artifactId, (String) null);
                    });

        } catch (Exception e) {
            log.warn("AQL resolution failed for {}:{} — {}", groupId, artifactId, e.getMessage());
            return Map.entry(artifactId, (String) null);
        }
    }

    private String postAql(String aql) throws IOException, InterruptedException, SyncException, AqlNotAvailableException {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(config.url() + "/api/search/aql"))
                .header("Content-Type", "text/plain")
                .headers(authHeaders())
                .POST(HttpRequest.BodyPublishers.ofString(aql))
                .timeout(Duration.ofSeconds(config.readTimeoutSec()))
                .build();

        HttpResponse<String> resp = executeWithRetry(req);

        if (resp.statusCode() == 403 || resp.statusCode() == 404) {
            throw new AqlNotAvailableException("HTTP " + resp.statusCode());
        }
        if (resp.statusCode() != 200) {
            throw new SyncException("AQL returned HTTP " + resp.statusCode()
                    + ": " + resp.body().substring(0, Math.min(200, resp.body().length())));
        }
        return resp.body();
    }

    // ── Storage API path (fallback) ───────────────────────────────────

    /**
     * Fallback path using the Artifactory Storage REST API.
     *
     * GET /api/storage/{repo}/{group}/{artifact}
     * Returns a directory listing; we pick the highest stable version.
     */
    private Map<String, String> resolveViaStorageApi(Map<String, String> artifacts)
            throws SyncException {

        log.info("Using Storage API for {} artifacts", artifacts.size());

        List<CompletableFuture<Map.Entry<String, String>>> futures = artifacts.entrySet()
                .stream()
                .map(e -> CompletableFuture.supplyAsync(
                        () -> resolveOneViaStorageApi(e.getValue(), e.getKey()),
                        pool))
                .collect(Collectors.toList());

        return collectResults(futures);
    }

    private Map.Entry<String, String> resolveOneViaStorageApi(String groupId, String artifactId) {
        String path  = groupId.replace('.', '/') + "/" + artifactId;
        String url   = config.url() + "/api/storage/" + config.repoKey() + "/" + path;

        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .headers(authHeaders())
                    .GET()
                    .timeout(Duration.ofSeconds(config.readTimeoutSec()))
                    .build();

            HttpResponse<String> resp = executeWithRetry(req);

            if (resp.statusCode() == 404) {
                log.debug("Artifact not found in JFrog: {}:{}", groupId, artifactId);
                return Map.entry(artifactId, (String) null);
            }
            if (resp.statusCode() != 200) {
                log.warn("Storage API returned {} for {}:{}", resp.statusCode(), groupId, artifactId);
                return Map.entry(artifactId, (String) null);
            }

            StorageResponse storage = mapper.readValue(resp.body(), StorageResponse.class);

            String latestStable = storage.children.stream()
                    .map(c -> c.uri.replace("/", ""))
                    .filter(this::isStable)
                    .max(Comparator.comparing(v -> v, this::compareVersions))
                    .orElse(null);

            if (latestStable != null) {
                log.debug("Resolved {}:{} → {}", groupId, artifactId, latestStable);
            }
            return Map.entry(artifactId, latestStable);

        } catch (Exception e) {
            log.warn("Storage API failed for {}:{} — {}", groupId, artifactId, e.getMessage());
            return Map.entry(artifactId, (String) null);
        }
    }

    // ── HTTP retry logic ──────────────────────────────────────────────

    private HttpResponse<String> executeWithRetry(HttpRequest req)
            throws IOException, InterruptedException, SyncException {

        int attempts = 0;
        while (true) {
            attempts++;
            try {
                HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());

                // Retry on 429 (rate limit) and 5xx (server errors)
                if ((resp.statusCode() == 429 || resp.statusCode() >= 500)
                        && attempts < config.retryMax()) {
                    long delay = RETRY_DELAY_MS * attempts;
                    log.warn("HTTP {} — retrying in {}ms (attempt {}/{})",
                            resp.statusCode(), delay, attempts, config.retryMax());
                    Thread.sleep(delay);
                    continue;
                }
                return resp;

            } catch (IOException e) {
                if (attempts >= config.retryMax()) throw e;
                log.warn("Network error — retrying (attempt {}/{}): {}",
                        attempts, config.retryMax(), e.getMessage());
                Thread.sleep(RETRY_DELAY_MS * attempts);
            }
        }
    }

    // ── Auth headers ──────────────────────────────────────────────────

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

    // ── Helpers ───────────────────────────────────────────────────────

    private String extractVersionFromPath(String path, String artifactId) {
        // path looks like: "com/example/my-artifact/1.2.3"
        String[] parts = path.split("/");
        if (parts.length == 0) return null;
        String last = parts[parts.length - 1];
        // Confirm it looks like a version, not the artifact dir itself
        return (last.matches("\\d.*") || last.contains(".")) ? last : null;
    }

    private boolean isStable(String version) {
        if (version == null || version.isBlank()) return false;
        String lower = version.toLowerCase(Locale.ROOT);
        return UNSTABLE_MARKERS.stream().noneMatch(lower::contains);
    }

    private int compareVersions(String a, String b) {
        // Numeric segment comparison (same as VersionComparator)
        String[] pa = a.replaceAll("[^0-9.]", "").split("\\.");
        String[] pb = b.replaceAll("[^0-9.]", "").split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int na = i < pa.length && !pa[i].isBlank() ? Integer.parseInt(pa[i]) : 0;
            int nb = i < pb.length && !pb[i].isBlank() ? Integer.parseInt(pb[i]) : 0;
            if (na != nb) return Integer.compare(na, nb);
        }
        return 0;
    }

    private Map<String, String> collectResults(
            List<CompletableFuture<Map.Entry<String, String>>> futures)
            throws SyncException {

        Map<String, String> result = new LinkedHashMap<>();
        try {
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                    .get(5, TimeUnit.MINUTES);
            for (var f : futures) {
                var entry = f.get();
                if (entry.getValue() != null) {
                    result.put(entry.getKey(), entry.getValue());
                }
            }
        } catch (ExecutionException | TimeoutException | InterruptedException e) {
            throw new SyncException("Parallel resolution failed: " + e.getMessage(), e);
        }
        return result;
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }

    // ── API response shapes ───────────────────────────────────────────

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class AqlResponse {
        public List<AqlItem> results = List.of();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class AqlItem {
        public String path;
        public String name;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class StorageResponse {
        public List<StorageChild> children = List.of();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class StorageChild {
        public String  uri;
        public boolean folder;
    }

    // ── Exceptions ────────────────────────────────────────────────────

    public static class SyncException extends Exception {
        public SyncException(String msg)              { super(msg); }
        public SyncException(String msg, Throwable c) { super(msg, c); }
    }

    private static class AqlNotAvailableException extends Exception {
        public AqlNotAvailableException(String msg) { super(msg); }
    }
}
