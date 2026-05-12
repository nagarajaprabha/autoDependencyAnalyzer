package com.mavenguardian.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.mavenguardian.config.JFrogConfig;
import com.mavenguardian.model.GuardianKnowledgeBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Orchestrates a full sync of the Guardian knowledge base against JFrog Artifactory.
 *
 * Sync steps:
 *  1. Load current knowledge base (bundled JSON or cached file)
 *  2. Build artifact → groupId map from the knowledge base
 *  3. Ask JFrogSyncClient to resolve latest stable version for each artifact
 *  4. Merge: update versions where JFrog returned a newer stable version
 *  5. Write updated JSON to the cache path
 *  6. Signal GuardianKnowledgeBase to reload from the new file
 *
 * The sync is designed to be safe:
 *  - If JFrog is unreachable, the existing (cached or bundled) KB is used
 *  - Individual artifact failures are logged and skipped; others continue
 *  - Version downgrades are never applied
 *  - The previous cache file is kept as a .bak for rollback
  * @author Nagaraja
 */
public class KnowledgeBaseSync {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseSync.class);

    private static final DateTimeFormatter TS_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    /** Default cache location: ~/.guardian/knowledge-base-cache.json */
    public static final Path DEFAULT_CACHE_PATH =
            Paths.get(System.getProperty("user.home"), ".guardian", "knowledge-base-cache.json");

    private final JFrogConfig  jfrogConfig;
    private final Path         cachePath;
    private final ObjectMapper mapper;

    public KnowledgeBaseSync(JFrogConfig jfrogConfig) {
        this(jfrogConfig, DEFAULT_CACHE_PATH);
    }

    public KnowledgeBaseSync(JFrogConfig jfrogConfig, Path cachePath) {
        this.jfrogConfig = jfrogConfig;
        this.cachePath   = cachePath;
        this.mapper      = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    }

    // ── Public API ────────────────────────────────────────────────────

    /**
     * Runs a full sync and returns the updated knowledge base.
     * On any failure the existing KB is returned unchanged.
     */
    public SyncResult sync() {
        log.info("Starting Guardian knowledge-base sync against JFrog: {}",
                jfrogConfig.toRedactedString());

        // Load current knowledge base raw JSON
        KbJson currentKb = loadCurrentKbJson();

        // Build artifact → groupId lookup
        Map<String, String> artifactToGroup = buildArtifactGroupMap(currentKb);
        log.info("Querying JFrog for {} artifacts", artifactToGroup.size());

        // Resolve latest versions from JFrog
        Map<String, String> jfrogVersions;
        try (JFrogSyncClient client = new JFrogSyncClient(jfrogConfig)) {
            jfrogVersions = client.resolveLatestVersions(artifactToGroup);
        } catch (JFrogSyncClient.SyncException e) {
            log.error("JFrog sync failed — using existing knowledge base. Cause: {}", e.getMessage());
            return SyncResult.failed(e.getMessage(), GuardianKnowledgeBase.loadFromPath(cachePath));
        }

        // Merge resolved versions into the KB
        MergeReport mergeReport = mergeVersions(currentKb, jfrogVersions);

        // Write updated KB to cache
        try {
            writeCacheFile(currentKb);
        } catch (IOException e) {
            log.error("Failed to write cache file: {}", e.getMessage());
            return SyncResult.failed("Cache write failed: " + e.getMessage(),
                    GuardianKnowledgeBase.loadFromPath(cachePath));
        }

        // Reload from the new cache file
        GuardianKnowledgeBase updatedKb = GuardianKnowledgeBase.loadFromPath(cachePath);

        log.info("Sync complete. Updated: {} versions, Skipped: {} (downgrade/unchanged), Not found: {}",
                mergeReport.updated, mergeReport.skipped, mergeReport.notFound);

        return SyncResult.success(mergeReport, updatedKb);
    }

    // ── Merge logic ───────────────────────────────────────────────────

    /**
     * Merges JFrog-resolved versions into the current KB JSON.
     *
     * Rules:
     *  - Only update if JFrog version is NEWER than the current version
     *  - Never downgrade (protects against JFrog having an old snapshot as "latest")
     *  - Log every change at INFO level
     */
    private MergeReport mergeVersions(KbJson kb, Map<String, String> jfrogVersions) {
        int updated = 0, skipped = 0, notFound = 0;
        List<VersionChange> changes = new ArrayList<>();

        for (Map.Entry<String, String> entry : new TreeMap<>(kb.managedVersions).entrySet()) {
            String artifactId = entry.getKey();
            String currentVer = entry.getValue();
            String jfrogVer   = jfrogVersions.get(artifactId);

            if (jfrogVer == null) {
                log.debug("Not found in JFrog: {} (keeping {})", artifactId, currentVer);
                notFound++;
                continue;
            }

            if (isNewer(jfrogVer, currentVer)) {
                log.info("  ⬆ {} : {} → {}", artifactId, currentVer, jfrogVer);
                kb.managedVersions.put(artifactId, jfrogVer);
                changes.add(new VersionChange(artifactId, currentVer, jfrogVer));
                updated++;
            } else {
                log.debug("  = {} : {} (JFrog: {}) — no update needed",
                        artifactId, currentVer, jfrogVer);
                skipped++;
            }
        }

        // Update sync metadata
        kb.lastSyncedAt  = TS_FMT.format(Instant.now());
        kb.lastSyncedRepo = jfrogConfig.repoKey();

        return new MergeReport(updated, skipped, notFound, changes);
    }

    // ── Cache I/O ─────────────────────────────────────────────────────

    private void writeCacheFile(KbJson kb) throws IOException {
        Files.createDirectories(cachePath.getParent());

        // Keep previous cache as .bak for rollback
        if (Files.exists(cachePath)) {
            Path backup = cachePath.resolveSibling(cachePath.getFileName() + ".bak");
            Files.copy(cachePath, backup, StandardCopyOption.REPLACE_EXISTING);
            log.debug("Previous cache backed up to {}", backup);
        }

        mapper.writeValue(cachePath.toFile(), kb);
        log.info("Knowledge base cache written to {}", cachePath);
    }

    private KbJson loadCurrentKbJson() {
        // Prefer cache file (previously synced) over bundled resource
        if (Files.exists(cachePath)) {
            try {
                KbJson kb = mapper.readValue(cachePath.toFile(), KbJson.class);
                log.info("Loaded knowledge base from cache: {} (synced: {})",
                        cachePath, kb.lastSyncedAt != null ? kb.lastSyncedAt : "never");
                return kb;
            } catch (IOException e) {
                log.warn("Cache file unreadable, falling back to bundled KB: {}", e.getMessage());
            }
        }

        // Fall back to bundled classpath resource
        try (InputStream is = getClass().getClassLoader()
                .getResourceAsStream("guardian-knowledge-base.json")) {
            if (is == null) throw new IllegalStateException("Bundled KB not found on classpath");
            KbJson kb = mapper.readValue(is, KbJson.class);
            log.info("Loaded bundled knowledge base (guardianVersion={})", kb.guardianVersion);
            return kb;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load knowledge base", e);
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────

    /**
     * Builds a map of artifactId → groupId by reverse-mapping the
     * artifactToBom lookup in the knowledge base.
     *
     * We need the groupId to construct the correct Artifactory path
     * (e.g. com/fasterxml/jackson/core/jackson-databind/...).
     */
    private Map<String, String> buildArtifactGroupMap(KbJson kb) {
        // Static groupId lookup for known Maven coordinates.
        // This map is maintained alongside the knowledge base JSON.
        Map<String, String> known = GuardianKnowledgeBase.ARTIFACT_GROUP_MAP;

        Map<String, String> result = new LinkedHashMap<>();
        for (String artifactId : kb.managedVersions.keySet()) {
            String groupId = known.getOrDefault(artifactId, inferGroupId(artifactId));
            result.put(artifactId, groupId);
        }
        return result;
    }

    /**
     * Best-effort groupId inference for artifacts not in the static map.
     * Covers common Spring Boot / Spring Cloud naming patterns.
     */
    private String inferGroupId(String artifactId) {
        if (artifactId.startsWith("spring-boot"))   return "org.springframework.boot";
        if (artifactId.startsWith("spring-cloud"))  return "org.springframework.cloud";
        if (artifactId.startsWith("spring-kafka"))  return "org.springframework.kafka";
        if (artifactId.startsWith("spring-security")) return "org.springframework.security";
        if (artifactId.startsWith("spring-batch"))  return "org.springframework.batch";
        if (artifactId.startsWith("micrometer"))    return "io.micrometer";
        if (artifactId.startsWith("opentelemetry")) return "io.opentelemetry";
        if (artifactId.startsWith("jackson"))       return "com.fasterxml.jackson.core";
        if (artifactId.startsWith("logback"))       return "ch.qos.logback";
        if (artifactId.startsWith("junit"))         return "org.junit.jupiter";
        if (artifactId.startsWith("mockito"))       return "org.mockito";
        if (artifactId.startsWith("testcontainers")) return "org.testcontainers";
        log.debug("Unknown groupId for artifact '{}' — will skip if not in JFrog", artifactId);
        return "unknown";
    }

    private boolean isNewer(String candidate, String current) {
        if (candidate == null || current == null) return false;
        // Simple numeric segment comparison
        String[] ca = candidate.replaceAll("[^0-9.]", ".").split("\\.");
        String[] cu = current.replaceAll("[^0-9.]", ".").split("\\.");
        int len = Math.max(ca.length, cu.length);
        for (int i = 0; i < len; i++) {
            int na = safeInt(ca, i);
            int nb = safeInt(cu, i);
            if (na > nb) return true;
            if (na < nb) return false;
        }
        return false;
    }

    private int safeInt(String[] parts, int i) {
        if (i >= parts.length || parts[i].isBlank()) return 0;
        try { return Integer.parseInt(parts[i]); } catch (NumberFormatException e) { return 0; }
    }

    // ── Result types ──────────────────────────────────────────────────

    public record SyncResult(
            boolean success,
            String  failureReason,
            MergeReport mergeReport,
            GuardianKnowledgeBase updatedKb
    ) {
        static SyncResult success(MergeReport r, GuardianKnowledgeBase kb) {
            return new SyncResult(true, null, r, kb);
        }
        static SyncResult failed(String reason, GuardianKnowledgeBase kb) {
            return new SyncResult(false, reason, null, kb);
        }
    }

    public record MergeReport(
            int updated,
            int skipped,
            int notFound,
            List<VersionChange> changes
    ) {}

    public record VersionChange(
            String artifactId,
            String oldVersion,
            String newVersion
    ) {}

    // ── JSON shape (matches guardian-knowledge-base.json exactly) ─────

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public static class KbJson {
        public String guardianVersion;
        public Map<String, String> managedVersions = new LinkedHashMap<>();
        public Map<String, String> artifactToBom   = new LinkedHashMap<>();
        public Map<String, Object> starters        = new LinkedHashMap<>();
        public String lastSyncedAt;
        public String lastSyncedRepo;
    }
}
