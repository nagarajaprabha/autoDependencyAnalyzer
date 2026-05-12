package com.mavenguardian.model;

/**
 * Represents one {@code <dependency>} entry parsed from a pom.xml.
 * Immutable value object — created by the parser, enriched by the analyzer.
  * @author Nagaraja
 */
public record Dependency(
        String groupId,
        String artifactId,
        String version,       // null when not hardcoded (inherited from BOM)
        String scope,         // compile, test, provided, runtime — default compile
        boolean optional
) {
    public Dependency {
        groupId   = groupId   != null ? groupId.trim()   : "";
        artifactId= artifactId!= null ? artifactId.trim(): "";
        version   = version   != null && !version.isBlank() ? version.trim() : null;
        scope     = scope     != null && !scope.isBlank()   ? scope.trim()   : "compile";
    }

    public boolean hasHardcodedVersion() {
        return version != null;
    }

    public boolean isTestScope() {
        return "test".equalsIgnoreCase(scope);
    }

    public String coords() {
        return groupId + ":" + artifactId + (version != null ? ":" + version : "");
    }
}
