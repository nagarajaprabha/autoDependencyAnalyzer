package com.mavenguardian;

import com.mavenguardian.analyzer.DependencyAnalyzer;
import com.mavenguardian.model.AnalysisResult;
import com.mavenguardian.model.GuardianKnowledgeBase;
import com.mavenguardian.model.ParsedPom;
import io.github.nagaraja.mavenguardian.model.*;
import com.mavenguardian.model.AnalysisResult.*;
import com.mavenguardian.parser.PomParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.*;

/**
 * @author Nagaraja
 */
class DependencyAnalyzerTest {

    private static GuardianKnowledgeBase kb;
    private static DependencyAnalyzer analyzer;
    private static PomParser parser;

    @BeforeAll
    static void setup() {
        kb       = GuardianKnowledgeBase.load();
        analyzer = new DependencyAnalyzer(kb);
        parser   = new PomParser();
    }

    @Test
    void marksOutdatedDependency() throws Exception {
        AnalysisResult result = analyze("""
                <dependencies>
                  <dependency>
                    <groupId>org.postgresql</groupId>
                    <artifactId>postgresql</artifactId>
                    <version>42.5.0</version>
                  </dependency>
                </dependencies>
                """);
        EnrichedDependency dep = result.enrichedDependencies().get(0);
        assertThat(dep.versionStatus()).isEqualTo(VersionStatus.OUTDATED);
        assertThat(dep.migrationAction()).isEqualTo(MigrationAction.REMOVE_VERSION);
        assertThat(dep.guardianVersion()).isEqualTo("42.7.3");
    }

    @Test
    void marksCurrentDependency() throws Exception {
        AnalysisResult result = analyze("""
                <dependencies>
                  <dependency>
                    <groupId>org.postgresql</groupId>
                    <artifactId>postgresql</artifactId>
                    <version>42.7.3</version>
                  </dependency>
                </dependencies>
                """);
        assertThat(result.enrichedDependencies().get(0).versionStatus()).isEqualTo(VersionStatus.CURRENT);
    }

    @Test
    void marksInheritedVersionAsNoChange() throws Exception {
        AnalysisResult result = analyze("""
                <dependencies>
                  <dependency>
                    <groupId>org.postgresql</groupId>
                    <artifactId>postgresql</artifactId>
                  </dependency>
                </dependencies>
                """);
        EnrichedDependency dep = result.enrichedDependencies().get(0);
        assertThat(dep.versionStatus()).isEqualTo(VersionStatus.INHERITED);
        assertThat(dep.migrationAction()).isEqualTo(MigrationAction.NO_CHANGE);
    }

    @Test
    void marksUnknownDepAsKeepVersion() throws Exception {
        AnalysisResult result = analyze("""
                <dependencies>
                  <dependency>
                    <groupId>com.internal</groupId>
                    <artifactId>our-private-lib</artifactId>
                    <version>3.0.0</version>
                  </dependency>
                </dependencies>
                """);
        EnrichedDependency dep = result.enrichedDependencies().get(0);
        assertThat(dep.versionStatus()).isEqualTo(VersionStatus.UNKNOWN);
        assertThat(dep.migrationAction()).isEqualTo(MigrationAction.KEEP_VERSION);
        assertThat(dep.owningBom()).isNull();
    }

    @Test
    void recommendsRestServiceStarter() throws Exception {
        AnalysisResult result = analyze("""
                <dependencies>
                  <dependency><groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-web</artifactId><version>3.0.0</version></dependency>
                  <dependency><groupId>com.nimbusds</groupId>
                    <artifactId>nimbus-jose-jwt</artifactId><version>9.0</version></dependency>
                </dependencies>
                """);
        assertThat(result.recommendedStarter()).isEqualTo("starter-rest-service");
    }

    @Test
    void recommendsKafkaStarterWhenKafkaPresent() throws Exception {
        AnalysisResult result = analyze("""
                <dependencies>
                  <dependency><groupId>org.apache.kafka</groupId>
                    <artifactId>kafka-clients</artifactId><version>3.0.0</version></dependency>
                  <dependency><groupId>org.postgresql</groupId>
                    <artifactId>postgresql</artifactId><version>42.5.0</version></dependency>
                </dependencies>
                """);
        assertThat(result.recommendedStarter()).isEqualTo("starter-kafka-consumer");
    }

    @Test
    void countsMetricsCorrectly() throws Exception {
        AnalysisResult result = analyze("""
                <dependencies>
                  <dependency><groupId>org.postgresql</groupId>
                    <artifactId>postgresql</artifactId><version>42.5.0</version></dependency>
                  <dependency><groupId>org.slf4j</groupId>
                    <artifactId>slf4j-api</artifactId><version>2.0.13</version></dependency>
                  <dependency><groupId>com.internal</groupId>
                    <artifactId>private-lib</artifactId><version>1.0</version></dependency>
                </dependencies>
                """);
        assertThat(result.totalDeps()).isEqualTo(3);
        assertThat(result.outdatedDeps()).isEqualTo(1);   // postgresql
        assertThat(result.unmanagedDeps()).isEqualTo(1);  // private-lib
        assertThat(result.managedByGuardian()).isEqualTo(2);
    }

    private AnalysisResult analyze(String depsXml) throws PomParser.PomParseException {
        String xml = "<project><groupId>test</groupId><artifactId>test</artifactId>"
                + "<version>1.0</version>" + depsXml + "</project>";
        ParsedPom pom = parser.parse(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),
                Path.of("test-pom.xml"));
        return analyzer.analyze(pom);
    }
}
