package com.mavenguardian.model;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * The full parsed content of a pom.xml that is relevant to Guardian analysis.
  * @author Nagaraja
 */
public record ParsedPom(
        Path sourceFile,
        String groupId,
        String artifactId,
        String version,
        String packaging,
        List<Dependency> dependencies,
        List<Dependency> managedDependencies,  // from <dependencyManagement>
        Map<String, String> properties,        // all <properties> key=value
        boolean hasParent,
        String parentGroupId,
        String parentArtifactId,
        String parentVersion,
        boolean alreadyUsesGuardian,           // already imports a Guardian BOM/starter

        /**
         * All sections the migrator must carry over verbatim:
         * Sonar config, build plugins, profiles, tool properties, exclusions, etc.
         */
        PreservedSections preserved
) {
    public String displayName() {
        String g = groupId != null && !groupId.isBlank() ? groupId : "unknown";
        String a = artifactId != null && !artifactId.isBlank() ? artifactId : "unknown";
        String v = version != null && !version.isBlank() ? version : "?";
        return g + ":" + a + ":" + v;
    }
}
