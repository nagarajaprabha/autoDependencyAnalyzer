package com.mavenguardian.migrator;

import com.mavenguardian.model.AnalysisResult;
import com.mavenguardian.model.AnalysisResult.EnrichedDependency;
import com.mavenguardian.model.AnalysisResult.MigrationAction;
import com.mavenguardian.model.Dependency;
import com.mavenguardian.model.ParsedPom;
import com.mavenguardian.model.PreservedSections;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Generates a migrated {@code pom.xml} from an {@link AnalysisResult}.
 *
 * What changes:
 *  - Guardian starter (or domain BOMs) injected into {@code <dependencyManagement>}
 *  - {@code <version>} tags removed from Guardian-managed dependencies
 *  - Outdated versions annotated with upgrade comments
 *  - Version-only properties stripped from {@code <properties>}
 *
 * What is always preserved verbatim:
 *  - All {@code sonar.*} properties (exclusions, coverage paths, project key, etc.)
 *  - All other tool properties (checkstyle.*, pmd.*, jacoco.*, enforcer.*, etc.)
 *  - All custom non-version properties (encoding, java.version, app-specific flags)
 *  - {@code <build>} — plugins, plugin config, resources, finalName, everything
 *  - {@code <profiles>} — every profile block in its entirety
 *  - {@code <reporting>} — report plugins
 *  - {@code <distributionManagement>}, {@code <repositories>}, {@code <pluginRepositories>}
 *  - {@code <scm>}, {@code <ciManagement>}, {@code <issueManagement>}
 *  - {@code <exclusions>} inside each {@code <dependency>}
  * @author Nagaraja
 */
public class PomMigrator {

    private static final String GUARDIAN_GROUP   = "io.github.maven-guardian";
    private static final String GUARDIAN_VERSION = "1.0.0";
    private static final String I = "  ";   // 2-space indent unit

    public enum MigrationMode {
        /** Single recommended starter — simplest, covers entire domain. */
        STARTER,
        /** Individual domain BOMs — more control, picks only what's needed. */
        RAW_BOMS
    }

    public String migrate(AnalysisResult result, MigrationMode mode) {
        ParsedPom         pom  = result.pom();
        PreservedSections pres = pom.preserved();
        StringBuilder     sb   = new StringBuilder(4096);

        // ── XML header ────────────────────────────────────────────
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<project xmlns=\"http://maven.apache.org/POM/4.0.0\"\n");
        sb.append("         xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n");
        sb.append("         xsi:schemaLocation=\"http://maven.apache.org/POM/4.0.0\n");
        sb.append("         http://maven.apache.org/xsd/maven-4.0.0.xsd\">\n");
        sb.append("  <modelVersion>4.0.0</modelVersion>\n\n");

        // ── Coordinates ───────────────────────────────────────────
        tag(sb, 1, "groupId",    pom.groupId());
        tag(sb, 1, "artifactId", pom.artifactId());
        tag(sb, 1, "version",    pom.version());
        if (!"jar".equals(pom.packaging())) tag(sb, 1, "packaging", pom.packaging());
        sb.append("\n");

        // ── Properties ────────────────────────────────────────────
        // Emit custom props (sonar.*, tool props, encoding, etc.) but NOT version props
        if (!pres.customProperties().isEmpty()) {
            sb.append("  <properties>\n");
            sb.append("\n");

            // Group Sonar properties together with a header comment
            Map<String, String> sonarProps = pres.customProperties().entrySet().stream()
                    .filter(e -> e.getKey().startsWith("sonar."))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                            (a, b) -> a, java.util.LinkedHashMap::new));

            Map<String, String> otherToolProps = pres.customProperties().entrySet().stream()
                    .filter(e -> !e.getKey().startsWith("sonar."))
                    .filter(e -> pres.toolPropertyPrefixesFound().stream()
                            .anyMatch(e.getKey()::startsWith))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                            (a, b) -> a, java.util.LinkedHashMap::new));

            Map<String, String> generalProps = pres.customProperties().entrySet().stream()
                    .filter(e -> !sonarProps.containsKey(e.getKey()))
                    .filter(e -> !otherToolProps.containsKey(e.getKey()))
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                            (a, b) -> a, java.util.LinkedHashMap::new));

            // General custom properties first
            if (!generalProps.isEmpty()) {
                sb.append("    <!-- ── Project properties ── -->\n");
                generalProps.forEach((k, v) ->
                        sb.append("    <").append(k).append(">")
                          .append(v)
                          .append("</").append(k).append(">\n"));
                sb.append("\n");
            }

            // Other tool properties (jacoco, checkstyle, etc.)
            if (!otherToolProps.isEmpty()) {
                sb.append("    <!-- ── Tool configuration ── -->\n");
                otherToolProps.forEach((k, v) ->
                        sb.append("    <").append(k).append(">")
                          .append(v)
                          .append("</").append(k).append(">\n"));
                sb.append("\n");
            }

            // Sonar properties — clearly labelled, always last in properties
            if (!sonarProps.isEmpty()) {
                sb.append("    <!-- ── Sonar configuration (preserved from original POM) ── -->\n");
                sonarProps.forEach((k, v) ->
                        sb.append("    <").append(k).append(">")
                          .append(v)
                          .append("</").append(k).append(">\n"));
                sb.append("\n");
            }

            // Note: version properties deliberately omitted — Guardian BOMs manage them
            if (!pres.versionProperties().isEmpty()) {
                sb.append("    <!--\n");
                sb.append("      The following version properties have been REMOVED.\n");
                sb.append("      Maven Guardian BOMs manage these versions automatically.\n");
                pres.versionProperties().forEach((k, v) ->
                        sb.append("      ").append(k).append("=").append(v).append("\n"));
                sb.append("    -->\n\n");
            }

            sb.append("  </properties>\n\n");
        }

        // ── dependencyManagement ──────────────────────────────────
        sb.append("  <dependencyManagement>\n");
        sb.append("    <dependencies>\n\n");
        if (mode == MigrationMode.STARTER) {
            appendStarterImport(sb, result.recommendedStarter());
        } else {
            for (String bom : result.requiredBoms()) {
                appendBomImport(sb, bom);
                sb.append("\n");
            }
        }
        sb.append("    </dependencies>\n");
        sb.append("  </dependencyManagement>\n\n");

        // ── dependencies ──────────────────────────────────────────
        sb.append("  <dependencies>\n\n");
        appendDependencies(sb, result.enrichedDependencies(), pres.dependencyExclusions());
        sb.append("  </dependencies>\n\n");

        // ── build — preserved verbatim ────────────────────────────
        if (pres.hasBuildConfig()) {
            sb.append("  <!-- build configuration preserved from original POM -->\n");
            appendIndented(sb, pres.buildXml(), 1);
            sb.append("\n\n");
        }

        // ── reporting — preserved verbatim ────────────────────────
        if (pres.reportingXml() != null) {
            appendIndented(sb, pres.reportingXml(), 1);
            sb.append("\n\n");
        }

        // ── profiles — each preserved verbatim ───────────────────
        if (pres.hasProfiles()) {
            sb.append("  <profiles>\n\n");
            for (String profileXml : pres.profilesXml()) {
                appendIndented(sb, profileXml, 2);
                sb.append("\n\n");
            }
            sb.append("  </profiles>\n\n");
        }

        // ── optional sections — preserved verbatim ────────────────
        appendOptionalSection(sb, "distributionManagement", pres.distributionManagementXml());
        appendOptionalSection(sb, "repositories",           pres.repositoriesXml());
        appendOptionalSection(sb, "pluginRepositories",     pres.pluginRepositoriesXml());
        appendOptionalSection(sb, "scm",                    pres.scmXml());
        appendOptionalSection(sb, "ciManagement",           pres.ciManagementXml());
        appendOptionalSection(sb, "issueManagement",        pres.issueManagementXml());

        // ── Unmanaged deps note ───────────────────────────────────
        List<EnrichedDependency> unmanaged = result.enrichedDependencies().stream()
                .filter(e -> e.migrationAction() == MigrationAction.KEEP_VERSION)
                .collect(Collectors.toList());
        if (!unmanaged.isEmpty()) {
            sb.append("  <!--\n");
            sb.append("    UNMANAGED DEPENDENCIES — <version> tags kept as-is.\n");
            sb.append("    These are not yet in Maven Guardian. Consider contributing:\n");
            sb.append("    https://github.com/maven-guardian/maven-guardian\n\n");
            unmanaged.forEach(e -> sb.append("    ")
                    .append(e.original().groupId()).append(":")
                    .append(e.original().artifactId())
                    .append("  (").append(e.original().version()).append(")\n"));
            sb.append("  -->\n\n");
        }

        sb.append("</project>\n");
        return sb.toString();
    }

    // ── Dependency rendering ──────────────────────────────────────────

    private void appendDependencies(StringBuilder sb,
                                     List<EnrichedDependency> deps,
                                     Map<String, String> exclusions) {
        String currentBom = null;

        List<EnrichedDependency> sorted = deps.stream()
                .sorted((a, b) -> {
                    String ba = a.owningBom() != null ? a.owningBom() : "zzz-unmanaged";
                    String bb = b.owningBom() != null ? b.owningBom() : "zzz-unmanaged";
                    int c = ba.compareTo(bb);
                    if (c != 0) return c;
                    if (a.original().isTestScope() != b.original().isTestScope())
                        return Boolean.compare(a.original().isTestScope(), b.original().isTestScope());
                    return a.original().artifactId().compareTo(b.original().artifactId());
                })
                .collect(Collectors.toList());

        for (EnrichedDependency e : sorted) {
            Dependency dep = e.original();
            String bom = e.owningBom() != null ? e.owningBom() : "unmanaged";

            if (!bom.equals(currentBom)) {
                if (currentBom != null) sb.append("\n");
                sb.append("    <!-- ── ").append(bom).append(" ── -->\n");
                currentBom = bom;
            }

            sb.append("    <dependency>\n");
            tag(sb, 3, "groupId",    dep.groupId());
            tag(sb, 3, "artifactId", dep.artifactId());

            // Only include <version> for unmanaged deps
            if (e.migrationAction() == MigrationAction.KEEP_VERSION) {
                tag(sb, 3, "version", dep.version());
            }
            if (!"compile".equalsIgnoreCase(dep.scope())) {
                tag(sb, 3, "scope", dep.scope());
            }
            if (dep.optional()) {
                tag(sb, 3, "optional", "true");
            }

            // Re-attach original <exclusions> if present
            String exclusionKey = dep.groupId() + ":" + dep.artifactId();
            String exclusionXml = exclusions.get(exclusionKey);
            if (exclusionXml != null) {
                appendIndented(sb, exclusionXml, 3);
                sb.append("\n");
            }

            // Upgrade annotation
            if (e.versionStatus() == AnalysisResult.VersionStatus.OUTDATED) {
                sb.append("      <!-- ⬆ upgraded from ")
                  .append(dep.version()).append(" → ")
                  .append(e.guardianVersion()).append(" by Guardian -->\n");
            }

            sb.append("    </dependency>\n");
        }
    }

    // ── BOM / starter imports ─────────────────────────────────────────

    private void appendStarterImport(StringBuilder sb, String starter) {
        sb.append("      <!--\n");
        sb.append("        Maven Guardian Starter — single import covers all required BOMs.\n");
        sb.append("        Versions auto-updated weekly, CVE-scanned before every release.\n");
        sb.append("      -->\n");
        sb.append("      <dependency>\n");
        tag(sb, 4, "groupId",    GUARDIAN_GROUP);
        tag(sb, 4, "artifactId", starter);
        tag(sb, 4, "version",    GUARDIAN_VERSION);
        tag(sb, 4, "type",       "pom");
        tag(sb, 4, "scope",      "import");
        sb.append("      </dependency>\n\n");
    }

    private void appendBomImport(StringBuilder sb, String bomArtifact) {
        sb.append("      <dependency>\n");
        tag(sb, 4, "groupId",    GUARDIAN_GROUP);
        tag(sb, 4, "artifactId", bomArtifact);
        tag(sb, 4, "version",    GUARDIAN_VERSION);
        tag(sb, 4, "type",       "pom");
        tag(sb, 4, "scope",      "import");
        sb.append("      </dependency>\n");
    }

    // ── Formatting helpers ────────────────────────────────────────────

    private void tag(StringBuilder sb, int depth, String tag, String value) {
        if (value == null) return;
        sb.append(I.repeat(depth))
          .append("<").append(tag).append(">")
          .append(value)
          .append("</").append(tag).append(">\n");
    }

    /**
     * Appends a raw XML string indented to the given depth.
     * Each line of the serialized XML gets a leading indent.
     */
    private void appendIndented(StringBuilder sb, String rawXml, int depth) {
        if (rawXml == null || rawXml.isBlank()) return;
        String prefix = I.repeat(depth);
        for (String line : rawXml.split("\n")) {
            sb.append(prefix).append(line).append("\n");
        }
    }

    private void appendOptionalSection(StringBuilder sb, String tag, String rawXml) {
        if (rawXml == null || rawXml.isBlank()) return;
        appendIndented(sb, rawXml, 1);
        sb.append("\n\n");
    }
}
