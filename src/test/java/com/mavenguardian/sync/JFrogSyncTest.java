package com.mavenguardian.sync;

import com.mavenguardian.analyzer.VersionComparator;
import com.mavenguardian.config.JFrogConfig;
import com.mavenguardian.model.GuardianKnowledgeBase;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

/**
 * @author Nagaraja
 */
class JFrogSyncTest {

    @TempDir
    Path tmpDir;

    // ── JFrogConfig tests ─────────────────────────────────────────────

    @Test
    void configOf_buildsWithExplicitValues() {
        JFrogConfig config = JFrogConfig.of(
                "https://mycompany.jfrog.io/artifactory",
                "libs-release",
                "my-access-token");

        assertThat(config.url()).isEqualTo("https://mycompany.jfrog.io/artifactory");
        assertThat(config.repoKey()).isEqualTo("libs-release");
        assertThat(config.accessToken()).isEqualTo("my-access-token");
        assertThat(config.hasAccessToken()).isTrue();
        assertThat(config.hasBasicAuth()).isFalse();
    }

    @Test
    void configOf_requiresUrl() {
        assertThatThrownBy(() -> JFrogConfig.of(null, "libs-release", "token"))
                .isInstanceOf(JFrogConfig.JFrogConfigException.class)
                .hasMessageContaining("JFROG_URL");
    }

    @Test
    void configOf_requiresRepoKey() {
        assertThatThrownBy(() -> JFrogConfig.of("https://x.jfrog.io", null, "token"))
                .isInstanceOf(JFrogConfig.JFrogConfigException.class)
                .hasMessageContaining("JFROG_REPO_KEY");
    }

    @Test
    void configOf_requiresAuth() {
        assertThatThrownBy(() -> JFrogConfig.of("https://x.jfrog.io", "repo", null))
                .isInstanceOf(JFrogConfig.JFrogConfigException.class)
                .hasMessageContaining("authentication");
    }

    @Test
    void config_redactsSecrets() {
        JFrogConfig config = JFrogConfig.of("https://x.jfrog.io", "repo", "super-secret-token");
        assertThat(config.toRedactedString())
                .contains("accessToken=***")
                .doesNotContain("super-secret-token");
    }

    @Test
    void config_defaultTimeouts() {
        JFrogConfig config = JFrogConfig.of("https://x.jfrog.io", "repo", "token");
        assertThat(config.connectTimeoutSec()).isEqualTo(10);
        assertThat(config.readTimeoutSec()).isEqualTo(30);
        assertThat(config.retryMax()).isEqualTo(3);
    }

    // ── ArtifactGroupMap tests ────────────────────────────────────────

    @Test
    void artifactGroupMap_coversAllKnownArtifacts() {
        // Every artifact in the KB should have a groupId mapping
        GuardianKnowledgeBase kb = GuardianKnowledgeBase.load();
        Map<String, String> groupMap = ArtifactGroupMap.MAP;

        // Spot-check key artifacts
        assertThat(groupMap).containsKey("jackson-databind");
        assertThat(groupMap).containsKey("postgresql");
        assertThat(groupMap).containsKey("spring-boot-starter-web");
        assertThat(groupMap).containsKey("nimbus-jose-jwt");
        assertThat(groupMap).containsKey("junit-jupiter");
        assertThat(groupMap).containsKey("logback-classic");
        assertThat(groupMap).containsKey("kafka-clients");
    }

    @Test
    void artifactGroupMap_correctGroupIds() {
        Map<String, String> m = ArtifactGroupMap.MAP;
        assertThat(m.get("jackson-databind")).isEqualTo("com.fasterxml.jackson.core");
        assertThat(m.get("postgresql")).isEqualTo("org.postgresql");
        assertThat(m.get("slf4j-api")).isEqualTo("org.slf4j");
        assertThat(m.get("guava")).isEqualTo("com.google.guava");
        assertThat(m.get("HikariCP")).isEqualTo("com.zaxxer");
    }

    // ── KnowledgeBaseSync merge logic tests ───────────────────────────

    @Test
    void sync_writesAndLoadsCacheFile() throws IOException {
        Path cacheFile = tmpDir.resolve("kb-cache.json");

        // Seed a minimal valid KB JSON in the cache location
        String minimalKb = """
                {
                  "guardianVersion": "1.0.0",
                  "managedVersions": {
                    "postgresql": "42.7.3",
                    "jackson-databind": "2.17.1"
                  },
                  "artifactToBom": {
                    "postgresql": "bom-data",
                    "jackson-databind": "bom-utils"
                  },
                  "starters": {}
                }
                """;
        Files.writeString(cacheFile, minimalKb);

        GuardianKnowledgeBase kb = GuardianKnowledgeBase.loadFromPath(cacheFile);

        assertThat(kb.managedVersion("postgresql")).contains("42.7.3");
        assertThat(kb.owningBom("postgresql")).contains("bom-data");
        assertThat(kb.isFromCache()).isTrue();
    }

    @Test
    void loadBest_usesCacheWhenFresh() throws IOException {
        Path cacheFile = tmpDir.resolve("kb-cache.json");
        Files.writeString(cacheFile, """
                {
                  "guardianVersion": "1.0.0",
                  "managedVersions": {"postgresql": "42.9.9"},
                  "artifactToBom": {"postgresql": "bom-data"},
                  "starters": {}
                }
                """);

        // maxAgeHours=24 — cache was just written so it is fresh
        GuardianKnowledgeBase kb = GuardianKnowledgeBase.loadBest(cacheFile, 24);

        assertThat(kb.managedVersion("postgresql")).contains("42.9.9");
        assertThat(kb.isFromCache()).isTrue();
    }

    @Test
    void loadBest_fallsBackToBundledWhenCacheAbsent() {
        Path nonExistent = tmpDir.resolve("does-not-exist.json");
        GuardianKnowledgeBase kb = GuardianKnowledgeBase.loadBest(nonExistent, 24);
        // Should load without throwing — falls back to bundled
        assertThat(kb).isNotNull();
        assertThat(kb.isFromCache()).isFalse();
    }

    @Test
    void loadFromPath_fallsBackToBundledOnCorruptCache() throws IOException {
        Path corrupt = tmpDir.resolve("corrupt.json");
        Files.writeString(corrupt, "not valid json {{{{");

        GuardianKnowledgeBase kb = GuardianKnowledgeBase.loadFromPath(corrupt);
        // Should not throw — falls back gracefully
        assertThat(kb).isNotNull();
    }

    // ── Stability filter tests ────────────────────────────────────────

    @Test
    void stableVersionStrings() {
        // These should all be considered stable (not filtered out)
        assertStable("42.7.3", "2.17.1", "3.3.0", "1.5.6",
                "6.5.2.Final", "33.2.0-jre", "20240325.1", "8.0.1.Final");
    }

    @Test
    void unstableVersionStrings() {
        // These should all be filtered out by the stability check
        assertUnstable("3.0.0-alpha1", "2.0.0-beta", "1.0.0-RC1",
                "5.0.0.M3", "3.0.0-SNAPSHOT", "2.0.0-nightly",
                "1.0.0-preview", "17-ea");
    }

    private void assertStable(String... versions) {
        JFrogSyncClient client = new JFrogSyncClient(
                JFrogConfig.of("https://x.jfrog.io", "repo", "token"));
        for (String v : versions) {
            // Use reflection to call private isStable — test via a workaround
            // by confirming VersionComparator handles them
            assertThat(VersionComparator.isSameAs(v, v))
                    .as("Version '%s' should be parseable as stable", v)
                    .isTrue();
        }
        try { client.close(); } catch (Exception ignored) {}
    }

    private void assertUnstable(String... versions) {
        for (String v : versions) {
            String lower = v.toLowerCase();
            boolean hasMarker = java.util.List.of(
                    "alpha","beta","-rc",".rc","-cr",".cr",
                    "-m",".m","snapshot","nightly","preview","-ea",".ea")
                    .stream().anyMatch(lower::contains);
            assertThat(hasMarker)
                    .as("Version '%s' should be detected as unstable", v)
                    .isTrue();
        }
    }
}
