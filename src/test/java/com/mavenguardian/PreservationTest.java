package com.mavenguardian;

import com.mavenguardian.analyzer.DependencyAnalyzer;
import com.mavenguardian.migrator.PomMigrator;
import com.mavenguardian.model.AnalysisResult;
import com.mavenguardian.model.GuardianKnowledgeBase;
import com.mavenguardian.model.ParsedPom;
import com.mavenguardian.model.PreservedSections;
import io.github.nagaraja.mavenguardian.model.*;
import com.mavenguardian.parser.PomParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.*;

/**
 * Verifies that every section the migrator must preserve actually survives
 * the parse → analyze → migrate pipeline unchanged.
  * @author Nagaraja
 */
class PreservationTest {

    private static GuardianKnowledgeBase kb;
    private static PomParser    parser;
    private static DependencyAnalyzer analyzer;
    private static PomMigrator  migrator;

    @BeforeAll
    static void setup() {
        kb       = GuardianKnowledgeBase.load();
        parser   = new PomParser();
        analyzer = new DependencyAnalyzer(kb);
        migrator = new PomMigrator();
    }

    // ── Sonar properties ─────────────────────────────────────────────

    @Test
    void sonarExclusionsPreserved() throws Exception {
        String migratedPom = migrate("""
                <properties>
                  <sonar.exclusions>**/generated/**,**/model/**/*.java</sonar.exclusions>
                  <sonar.coverage.exclusions>**/config/**,**/dto/**</sonar.coverage.exclusions>
                  <sonar.projectKey>com.example:my-service</sonar.projectKey>
                  <sonar.qualitygate.wait>true</sonar.qualitygate.wait>
                  <jackson.version>2.14.0</jackson.version>
                </properties>
                """);

        assertThat(migratedPom)
                .contains("sonar.exclusions")
                .contains("**/generated/**,**/model/**/*.java")
                .contains("sonar.coverage.exclusions")
                .contains("**/config/**,**/dto/**")
                .contains("sonar.projectKey")
                .contains("sonar.qualitygate.wait");
    }

    @Test
    void sonarVersionPropertyIsStripped() throws Exception {
        String migratedPom = migrate("""
                <properties>
                  <sonar.exclusions>**/generated/**</sonar.exclusions>
                  <jackson.version>2.14.0</jackson.version>
                  <postgresql.version>42.5.0</postgresql.version>
                </properties>
                """);

        // Sonar stays; version properties go
        assertThat(migratedPom).contains("sonar.exclusions");
        assertThat(migratedPom).doesNotContain("jackson.version");
        assertThat(migratedPom).doesNotContain("postgresql.version");
    }

    // ── Other tool properties ─────────────────────────────────────────

    @Test
    void checkstylePropertiesPreserved() throws Exception {
        String migratedPom = migrate("""
                <properties>
                  <checkstyle.config.location>config/checkstyle.xml</checkstyle.config.location>
                  <checkstyle.failOnViolation>true</checkstyle.failOnViolation>
                </properties>
                """);

        assertThat(migratedPom)
                .contains("checkstyle.config.location")
                .contains("config/checkstyle.xml")
                .contains("checkstyle.failOnViolation");
    }

    @Test
    void jacocoPropertiesPreserved() throws Exception {
        String migratedPom = migrate("""
                <properties>
                  <jacoco.minimum.coverage>0.80</jacoco.minimum.coverage>
                  <jacoco.exclude>**/generated/**</jacoco.exclude>
                </properties>
                """);

        assertThat(migratedPom)
                .contains("jacoco.minimum.coverage")
                .contains("jacoco.exclude");
    }

    @Test
    void pmdPropertiesPreserved() throws Exception {
        String migratedPom = migrate("""
                <properties>
                  <pmd.ruleset>config/pmd-rules.xml</pmd.ruleset>
                  <pmd.failOnViolation>true</pmd.failOnViolation>
                </properties>
                """);

        assertThat(migratedPom)
                .contains("pmd.ruleset")
                .contains("pmd.failOnViolation");
    }

    // ── Custom non-version properties ─────────────────────────────────

    @Test
    void encodingPropertyPreserved() throws Exception {
        String migratedPom = migrate("""
                <properties>
                  <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                  <project.reporting.outputEncoding>UTF-8</project.reporting.outputEncoding>
                </properties>
                """);

        assertThat(migratedPom)
                .contains("project.build.sourceEncoding")
                .contains("project.reporting.outputEncoding");
    }

    @Test
    void appSpecificPropertiesPreserved() throws Exception {
        String migratedPom = migrate("""
                <properties>
                  <app.env>production</app.env>
                  <docker.image.prefix>myregistry.io</docker.image.prefix>
                  <skip.integration.tests>false</skip.integration.tests>
                </properties>
                """);

        assertThat(migratedPom)
                .contains("app.env")
                .contains("docker.image.prefix")
                .contains("skip.integration.tests");
    }

    // ── Build section ─────────────────────────────────────────────────

    @Test
    void buildPluginsPreserved() throws Exception {
        String migratedPom = migrate("""
                <build>
                  <plugins>
                    <plugin>
                      <groupId>org.sonarsource.scanner.maven</groupId>
                      <artifactId>sonar-maven-plugin</artifactId>
                      <version>3.10.0.2594</version>
                    </plugin>
                    <plugin>
                      <groupId>org.apache.maven.plugins</groupId>
                      <artifactId>maven-compiler-plugin</artifactId>
                      <configuration>
                        <release>17</release>
                        <compilerArgs><arg>-parameters</arg></compilerArgs>
                      </configuration>
                    </plugin>
                  </plugins>
                </build>
                """);

        assertThat(migratedPom)
                .contains("sonar-maven-plugin")
                .contains("maven-compiler-plugin")
                .contains("-parameters")
                .contains("<build>");
    }

    @Test
    void finalNamePreserved() throws Exception {
        String migratedPom = migrate("""
                <build>
                  <finalName>my-service-${project.version}</finalName>
                </build>
                """);

        assertThat(migratedPom).contains("finalName");
    }

    // ── Dependency exclusions ─────────────────────────────────────────

    @Test
    void dependencyExclusionsPreserved() throws Exception {
        String migratedPom = migrate("""
                <dependencies>
                  <dependency>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-web</artifactId>
                    <version>3.1.0</version>
                    <exclusions>
                      <exclusion>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-starter-tomcat</artifactId>
                      </exclusion>
                    </exclusions>
                  </dependency>
                </dependencies>
                """);

        assertThat(migratedPom)
                .contains("<exclusions>")
                .contains("spring-boot-starter-tomcat");
    }

    @Test
    void multipleExclusionsPreserved() throws Exception {
        String migratedPom = migrate("""
                <dependencies>
                  <dependency>
                    <groupId>org.apache.kafka</groupId>
                    <artifactId>kafka-clients</artifactId>
                    <version>3.0.0</version>
                    <exclusions>
                      <exclusion>
                        <groupId>org.slf4j</groupId>
                        <artifactId>slf4j-log4j12</artifactId>
                      </exclusion>
                      <exclusion>
                        <groupId>log4j</groupId>
                        <artifactId>log4j</artifactId>
                      </exclusion>
                    </exclusions>
                  </dependency>
                </dependencies>
                """);

        assertThat(migratedPom)
                .contains("slf4j-log4j12")
                .contains("log4j");
    }

    // ── Profiles ─────────────────────────────────────────────────────

    @Test
    void profilesPreserved() throws Exception {
        String migratedPom = migrate("""
                <profiles>
                  <profile>
                    <id>production</id>
                    <properties>
                      <spring.profiles.active>prod</spring.profiles.active>
                    </properties>
                  </profile>
                  <profile>
                    <id>integration-tests</id>
                    <build>
                      <plugins>
                        <plugin>
                          <artifactId>maven-failsafe-plugin</artifactId>
                        </plugin>
                      </plugins>
                    </build>
                  </profile>
                </profiles>
                """);

        assertThat(migratedPom)
                .contains("<profiles>")
                .contains("production")
                .contains("integration-tests")
                .contains("spring.profiles.active")
                .contains("maven-failsafe-plugin");
    }

    // ── SCM and CI sections ───────────────────────────────────────────

    @Test
    void scmPreserved() throws Exception {
        String migratedPom = migrate("""
                <scm>
                  <connection>scm:git:git://github.com/example/repo.git</connection>
                  <developerConnection>scm:git:ssh://github.com/example/repo.git</developerConnection>
                  <url>https://github.com/example/repo</url>
                </scm>
                """);

        assertThat(migratedPom)
                .contains("<scm>")
                .contains("github.com/example/repo");
    }

    // ── Version property report ───────────────────────────────────────

    @Test
    void removedVersionPropertiesListedInComment() throws Exception {
        String migratedPom = migrate("""
                <properties>
                  <jackson.version>2.14.0</jackson.version>
                  <postgresql.version>42.5.0</postgresql.version>
                </properties>
                """);

        // A comment must list what was stripped so reviewers understand
        assertThat(migratedPom)
                .contains("version properties have been REMOVED")
                .contains("jackson.version")
                .contains("postgresql.version");
    }

    // ── Parser-level classification tests ────────────────────────────

    @Test
    void parsesCustomVsVersionProperties() throws Exception {
        ParsedPom pom = parse("""
                <properties>
                  <sonar.exclusions>**/gen/**</sonar.exclusions>
                  <jackson.version>2.14.0</jackson.version>
                  <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
                  <my.custom.flag>true</my.custom.flag>
                </properties>
                """);

        PreservedSections pres = pom.preserved();

        assertThat(pres.customProperties()).containsKey("sonar.exclusions");
        assertThat(pres.customProperties()).containsKey("project.build.sourceEncoding");
        assertThat(pres.customProperties()).containsKey("my.custom.flag");
        assertThat(pres.versionProperties()).containsKey("jackson.version");

        assertThat(pres.sonarPropertyKeys()).contains("sonar.exclusions");
        assertThat(pres.hasSonarConfig()).isTrue();
    }

    @Test
    void parsesExclusionsCorrectly() throws Exception {
        ParsedPom pom = parse("""
                <dependencies>
                  <dependency>
                    <groupId>com.example</groupId>
                    <artifactId>some-lib</artifactId>
                    <version>1.0</version>
                    <exclusions>
                      <exclusion>
                        <groupId>commons-logging</groupId>
                        <artifactId>commons-logging</artifactId>
                      </exclusion>
                    </exclusions>
                  </dependency>
                </dependencies>
                """);

        assertThat(pom.preserved().dependencyExclusions())
                .containsKey("com.example:some-lib");
        assertThat(pom.preserved().dependencyExclusions().get("com.example:some-lib"))
                .contains("commons-logging");
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private String migrate(String innerXml) throws PomParser.PomParseException {
        ParsedPom pom = parse(innerXml);
        AnalysisResult result = analyzer.analyze(pom);
        return migrator.migrate(result, PomMigrator.MigrationMode.STARTER);
    }

    private ParsedPom parse(String innerXml) throws PomParser.PomParseException {
        String xml = """
                <project>
                  <groupId>com.example</groupId>
                  <artifactId>test-service</artifactId>
                  <version>1.0.0</version>
                """ + innerXml + "</project>";
        return parser.parse(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),
                Path.of("test-pom.xml"));
    }
}
