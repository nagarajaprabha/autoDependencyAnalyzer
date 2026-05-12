package com.mavenguardian.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mavenguardian.sync.ArtifactGroupMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * In-memory knowledge base of Guardian-managed artifact versions.
 *
 * Loading priority:
 *  1. {@link #loadFromPath(Path)}  — load from a synced cache file
 *  2. {@link #load()}              — load from bundled classpath JSON
 *
 * After a JFrog sync, the cache file is updated and the KB reloaded.
 * All queries are O(1) map lookups — the KB is immutable after construction.
 *
 * The static {@link #ARTIFACT_GROUP_MAP} is used by the sync client to
 * construct Artifactory paths (groupId must be known to build the URL).
  * @author Nagaraja
 */
public class GuardianKnowledgeBase {

    private static final Logger log = LoggerFactory.getLogger(GuardianKnowledgeBase.class);

    /** Artifact-to-groupId map exposed for the sync pipeline. */
    public static final Map<String, String> ARTIFACT_GROUP_MAP = ArtifactGroupMap.MAP;

    // ── State ─────────────────────────────────────────────────────────

    private final String                     guardianVersion;
    private final Map<String, String>        managedVersions;
    private final Map<String, String>        artifactToBom;
    private final Map<String, StarterInfo>   starters;
    private final String                     lastSyncedAt;
    private final String                     lastSyncedRepo;
    private final boolean                    fromCache;

    private GuardianKnowledgeBase(String guardianVersion,
                                   Map<String, String> managedVersions,
                                   Map<String, String> artifactToBom,
                                   Map<String, StarterInfo> starters,
                                   String lastSyncedAt,
                                   String lastSyncedRepo,
                                   boolean fromCache) {
        this.guardianVersion  = guardianVersion;
        this.managedVersions  = managedVersions;
        this.artifactToBom    = artifactToBom;
        this.starters         = starters;
        this.lastSyncedAt     = lastSyncedAt;
        this.lastSyncedRepo   = lastSyncedRepo;
        this.fromCache        = fromCache;
    }

    // ── Factories ─────────────────────────────────────────────────────

    /** Load from bundled classpath resource (always available). */
    public static GuardianKnowledgeBase load() {
        ObjectMapper mapper = new ObjectMapper();
        try (InputStream is = GuardianKnowledgeBase.class.getClassLoader()
                .getResourceAsStream("guardian-knowledge-base.json")) {
            if (is == null)
                throw new IllegalStateException("guardian-knowledge-base.json not on classpath");
            return fromJson(mapper.readValue(is, KbJson.class), false);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load bundled knowledge base", e);
        }
    }

    /**
     * Load from a cache file written by the JFrog sync.
     * Falls back to the bundled KB if the file is missing or unreadable.
     */
    public static GuardianKnowledgeBase loadFromPath(Path cachePath) {
        if (cachePath == null || !Files.exists(cachePath)) {
            log.debug("Cache file not found at {}, using bundled KB", cachePath);
            return load();
        }
        ObjectMapper mapper = new ObjectMapper();
        try {
            KbJson json = mapper.readValue(cachePath.toFile(), KbJson.class);
            log.info("Loaded knowledge base from cache {} (synced: {})", cachePath, json.lastSyncedAt);
            return fromJson(json, true);
        } catch (IOException e) {
            log.warn("Cache file unreadable ({}), using bundled KB", e.getMessage());
            return load();
        }
    }

    /**
     * Load with the best available source:
     *  - Cache file if it exists and is newer than maxAgeHours
     *  - Otherwise bundled classpath JSON
     */
    public static GuardianKnowledgeBase loadBest(Path cachePath, int maxAgeHours) {
        if (cachePath != null && Files.exists(cachePath)) {
            try {
                long ageMs   = System.currentTimeMillis() - Files.getLastModifiedTime(cachePath).toMillis();
                long maxMs   = (long) maxAgeHours * 3600 * 1000;
                if (ageMs <= maxMs) {
                    return loadFromPath(cachePath);
                }
                log.info("Cache is {}h old (max {}h) — sync recommended", ageMs / 3600000, maxAgeHours);
            } catch (IOException ignored) {}
        }
        return load();
    }

    private static GuardianKnowledgeBase fromJson(KbJson j, boolean fromCache) {
        return new GuardianKnowledgeBase(
                j.guardianVersion,
                j.managedVersions  != null ? j.managedVersions  : Map.of(),
                j.artifactToBom    != null ? j.artifactToBom    : Map.of(),
                j.starters         != null ? j.starters         : Map.of(),
                j.lastSyncedAt,
                j.lastSyncedRepo,
                fromCache);
    }

    // ── Queries ───────────────────────────────────────────────────────

    public String guardianVersion()             { return guardianVersion; }
    public String lastSyncedAt()                { return lastSyncedAt; }
    public String lastSyncedRepo()              { return lastSyncedRepo; }
    public boolean isFromCache()                { return fromCache; }
    public Map<String, StarterInfo> starters()  { return starters; }

    public Optional<String> managedVersion(String artifactId) {
        return Optional.ofNullable(managedVersions.get(artifactId));
    }

    public Optional<String> owningBom(String artifactId) {
        return Optional.ofNullable(artifactToBom.get(artifactId));
    }

    public boolean isManaged(String artifactId) {
        return artifactToBom.containsKey(artifactId);
    }

    public int managedArtifactCount()          { return managedVersions.size(); }

    /**
     * Recommends the most appropriate starter for a given set of artifact IDs.
     */
    public String recommendStarter(List<String> artifactIds) {
        boolean hasWeb      = artifactIds.stream().anyMatch(a -> a.contains("spring-boot-starter-web"));
        boolean hasSecurity = artifactIds.stream().anyMatch(a ->
                a.contains("security") || a.contains("nimbus") || a.contains("java-jwt"));
        boolean hasKafka    = artifactIds.stream().anyMatch(a ->
                a.contains("kafka") || a.equals("amqp-client"));
        boolean hasBatch    = artifactIds.stream().anyMatch(a -> a.contains("batch"));
        boolean hasDb       = artifactIds.stream().anyMatch(a ->
                List.of("postgresql","mysql-connector-j","mssql-jdbc","HikariCP",
                        "flyway-core","liquibase-core","hibernate-core","jooq","mybatis").contains(a));

        if (!hasWeb && !hasKafka && !hasBatch && !hasDb && !hasSecurity) return "starter-library";
        if (hasBatch)             return "starter-batch-job";
        if (hasKafka && !hasWeb)  return "starter-kafka-consumer";
        if (hasWeb && (hasKafka || (hasDb && hasSecurity))) return "starter-full-service";
        if (hasWeb)               return "starter-rest-service";
        if (hasDb)                return "starter-batch-job";
        return "starter-full-service";
    }

    // ── JSON shape ────────────────────────────────────────────────────

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class KbJson {
        public String guardianVersion;
        public Map<String, String> managedVersions;
        public Map<String, String> artifactToBom;
        public Map<String, StarterInfo> starters;
        public String lastSyncedAt;
        public String lastSyncedRepo;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class StarterInfo {
        public String description;
        public List<String> covers;
        public List<String> signals;
    }
}
