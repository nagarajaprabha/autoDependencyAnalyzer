package com.mavenguardian.model;

import java.util.List;
import java.util.Map;

/**
 * All sections of a pom.xml that the migrator must preserve verbatim.
 *
 * These are extracted by the parser as raw XML strings so the migrator can
 * write them back byte-for-byte without any interpretation or reformatting.
 *
 * Covers:
 *  - Sonar exclusions and all other tool properties (sonar.*, checkstyle.*, pmd.*)
 *  - Custom non-version properties (encoding, Java version, project-specific keys)
 *  - Build plugins and their full configuration blocks
 *  - Profiles (each profile preserved entirely)
 *  - Reporting section
 *  - Distribution management
 *  - Repositories / plugin repositories
 *  - SCM, CI management, issue management
 *  - Dependency exclusions within each <dependency>
  * @author Nagaraja
 */
public record PreservedSections(

        /**
         * Properties split into two buckets:
         *
         * "version properties" — keys ending in .version or matching known version
         * patterns. These are stripped because Guardian BOMs replace them.
         *
         * "custom properties" — everything else: sonar.*, checkstyle.*, encoding,
         * java.version, project-specific flags. These are always preserved.
         */
        Map<String, String> customProperties,      // preserved as-is
        Map<String, String> versionProperties,     // stripped (Guardian manages)

        /** Raw XML of <build> element, or null if absent. */
        String buildXml,

        /** Raw XML of <reporting> element, or null if absent. */
        String reportingXml,

        /** Raw XML of each <profile> element. */
        List<String> profilesXml,

        /** Raw XML of <distributionManagement>, or null. */
        String distributionManagementXml,

        /** Raw XML of <repositories>, or null. */
        String repositoriesXml,

        /** Raw XML of <pluginRepositories>, or null. */
        String pluginRepositoriesXml,

        /** Raw XML of <scm>, or null. */
        String scmXml,

        /** Raw XML of <ciManagement>, or null. */
        String ciManagementXml,

        /** Raw XML of <issueManagement>, or null. */
        String issueManagementXml,

        /**
         * Per-dependency exclusions, keyed by "groupId:artifactId".
         * Value is the raw XML of the <exclusions> block for that dependency.
         */
        Map<String, String> dependencyExclusions,

        /**
         * Sonar properties extracted separately so they can be reported
         * distinctly in the analysis output.
         * These are a subset of customProperties.
         */
        List<String> sonarPropertyKeys,

        /**
         * Other tool-specific property prefixes found (checkstyle, pmd, jacoco, etc.)
         * Used for reporting only.
         */
        List<String> toolPropertyPrefixesFound

) {
    /** Returns true if this POM has any Sonar configuration. */
    public boolean hasSonarConfig() {
        return !sonarPropertyKeys.isEmpty();
    }

    /** Returns true if there are any custom properties to preserve. */
    public boolean hasCustomProperties() {
        return !customProperties.isEmpty();
    }

    /** Returns true if there are any build plugins or configuration. */
    public boolean hasBuildConfig() {
        return buildXml != null && !buildXml.isBlank();
    }

    /** Returns true if there are any profiles. */
    public boolean hasProfiles() {
        return !profilesXml.isEmpty();
    }
}
