package com.mavenguardian.model;

import java.util.List;

/**
 * Full analysis result for one pom.xml.
 * Contains the original parsed POM plus enrichment from the Guardian knowledge base.
  * @author Nagaraja
 */
public record AnalysisResult(

        ParsedPom pom,

        /** Every dependency enriched with Guardian metadata. */
        List<EnrichedDependency> enrichedDependencies,

        /** Which Guardian starter best matches this project's dependency profile. */
        String recommendedStarter,

        /** Description of the recommended starter. */
        String recommendedStarterDescription,

        /** Domain BOMs required if the user prefers raw BOMs over a starter. */
        List<String> requiredBoms,

        /** Summary counts */
        int totalDeps,
        int managedByGuardian,
        int unmanagedDeps,
        int outdatedDeps,
        int hardcodedVersions,
        int versionlessAfterMigration   // hardcoded versions that can be removed
) {

    /** Enriched view of a single dependency with Guardian knowledge applied. */
    public record EnrichedDependency(
            Dependency original,
            String guardianVersion,      // null if not in Guardian
            String owningBom,            // e.g. "bom-data", null if not in Guardian
            VersionStatus versionStatus,
            MigrationAction migrationAction
    ) {
        public boolean isInGuardian() { return owningBom != null; }

        public boolean needsAttention() {
            return versionStatus == VersionStatus.OUTDATED
                    || migrationAction == MigrationAction.KEEP_VERSION;
        }
    }

    public enum VersionStatus {
        /** Dep has a hardcoded version that is older than Guardian's version. */
        OUTDATED,
        /** Dep has a hardcoded version that matches Guardian's version. */
        CURRENT,
        /** Dep has a hardcoded version NEWER than Guardian's (e.g. snapshot, internal fork). */
        AHEAD,
        /** Dep has no hardcoded version — already inheriting from a BOM. */
        INHERITED,
        /** Guardian doesn't know this artifact at all. */
        UNKNOWN
    }

    public enum MigrationAction {
        /** Remove the {@code <version>} tag — Guardian BOM manages it. */
        REMOVE_VERSION,
        /** Keep the {@code <version>} tag — not managed by Guardian. */
        KEEP_VERSION,
        /** Dep is already version-free; no change needed. */
        NO_CHANGE
    }
}
