package com.mavenguardian.analyzer;

import com.mavenguardian.model.AnalysisResult;
import com.mavenguardian.model.Dependency;
import com.mavenguardian.model.GuardianKnowledgeBase;
import com.mavenguardian.model.ParsedPom;
import com.mavenguardian.model.*;
import com.mavenguardian.model.AnalysisResult.*;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Core analysis engine.
 *
 * Takes a {@link ParsedPom} and a {@link GuardianKnowledgeBase} and produces
 * a fully enriched {@link AnalysisResult} with:
 *  - Per-dependency version status (outdated / current / unknown)
 *  - Migration actions (remove version / keep / no change)
 *  - Recommended starter
 *  - Required domain BOMs
 *  - Summary metrics
  * @author Nagaraja
 */
public class DependencyAnalyzer {

    private final GuardianKnowledgeBase kb;

    public DependencyAnalyzer(GuardianKnowledgeBase kb) {
        this.kb = kb;
    }

    public AnalysisResult analyze(ParsedPom pom) {
        List<EnrichedDependency> enriched = pom.dependencies().stream()
                .map(this::enrich)
                .collect(Collectors.toList());

        List<String> artifactIds = pom.dependencies().stream()
                .map(Dependency::artifactId)
                .collect(Collectors.toList());

        String recommendedStarter = kb.recommendStarter(artifactIds);
        String starterDescription = Optional.ofNullable(kb.starters().get(recommendedStarter))
                .map(s -> s.description)
                .orElse("Custom configuration");

        // Required BOMs = unique owning BOMs of all managed dependencies
        List<String> requiredBoms = enriched.stream()
                .map(EnrichedDependency::owningBom)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .collect(Collectors.toList());

        // Metrics
        int total       = enriched.size();
        int managed     = (int) enriched.stream().filter(EnrichedDependency::isInGuardian).count();
        int unmanaged   = total - managed;
        int outdated    = (int) enriched.stream().filter(e -> e.versionStatus() == VersionStatus.OUTDATED).count();
        int hardcoded   = (int) pom.dependencies().stream().filter(Dependency::hasHardcodedVersion).count();
        int versionless = (int) enriched.stream()
                .filter(e -> e.migrationAction() == MigrationAction.REMOVE_VERSION).count();

        return new AnalysisResult(
                pom, enriched,
                recommendedStarter, starterDescription,
                requiredBoms,
                total, managed, unmanaged, outdated, hardcoded, versionless
        );
    }

    // ── Private ──────────────────────────────────────────────────────

    private EnrichedDependency enrich(Dependency dep) {
        String artifactId = dep.artifactId();
        Optional<String> guardianVersion = kb.managedVersion(artifactId);
        Optional<String> owningBom = kb.owningBom(artifactId);

        VersionStatus versionStatus = determineVersionStatus(dep, guardianVersion);
        MigrationAction action = determineMigrationAction(dep, owningBom.isPresent());

        return new EnrichedDependency(
                dep,
                guardianVersion.orElse(null),
                owningBom.orElse(null),
                versionStatus,
                action
        );
    }

    private VersionStatus determineVersionStatus(Dependency dep, Optional<String> guardianVersion) {
        if (guardianVersion.isEmpty()) return VersionStatus.UNKNOWN;
        if (!dep.hasHardcodedVersion()) return VersionStatus.INHERITED;

        String current   = dep.version();
        String reference = guardianVersion.get();

        if (VersionComparator.isOlderThan(current, reference)) return VersionStatus.OUTDATED;
        if (VersionComparator.isSameAs(current, reference))    return VersionStatus.CURRENT;
        return VersionStatus.AHEAD;
    }

    private MigrationAction determineMigrationAction(Dependency dep, boolean isInGuardian) {
        if (!dep.hasHardcodedVersion()) return MigrationAction.NO_CHANGE;
        if (isInGuardian) return MigrationAction.REMOVE_VERSION;
        return MigrationAction.KEEP_VERSION;
    }
}
