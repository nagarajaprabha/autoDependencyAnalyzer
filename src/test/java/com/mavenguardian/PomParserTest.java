package com.mavenguardian;

import com.mavenguardian.model.Dependency;
import com.mavenguardian.model.ParsedPom;
import com.mavenguardian.parser.PomParser;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.*;

/**
 * @author Nagaraja
 */
class PomParserTest {

    private final PomParser parser = new PomParser();
    private static final Path DUMMY = Path.of("test-pom.xml");

    @Test
    void parsesBasicCoordinates() throws Exception {
        ParsedPom pom = parse("""
                <project>
                  <groupId>com.example</groupId>
                  <artifactId>my-service</artifactId>
                  <version>1.2.3</version>
                </project>
                """);
        assertThat(pom.groupId()).isEqualTo("com.example");
        assertThat(pom.artifactId()).isEqualTo("my-service");
        assertThat(pom.version()).isEqualTo("1.2.3");
    }

    @Test
    void parsesDependencyWithVersion() throws Exception {
        ParsedPom pom = parse("""
                <project>
                  <groupId>com.example</groupId>
                  <artifactId>svc</artifactId>
                  <version>1.0.0</version>
                  <dependencies>
                    <dependency>
                      <groupId>org.postgresql</groupId>
                      <artifactId>postgresql</artifactId>
                      <version>42.5.4</version>
                    </dependency>
                  </dependencies>
                </project>
                """);
        assertThat(pom.dependencies()).hasSize(1);
        Dependency dep = pom.dependencies().get(0);
        assertThat(dep.artifactId()).isEqualTo("postgresql");
        assertThat(dep.version()).isEqualTo("42.5.4");
        assertThat(dep.hasHardcodedVersion()).isTrue();
    }

    @Test
    void parsesDependencyWithoutVersion() throws Exception {
        ParsedPom pom = parse("""
                <project>
                  <groupId>g</groupId><artifactId>a</artifactId><version>1</version>
                  <dependencies>
                    <dependency>
                      <groupId>org.postgresql</groupId>
                      <artifactId>postgresql</artifactId>
                    </dependency>
                  </dependencies>
                </project>
                """);
        assertThat(pom.dependencies().get(0).hasHardcodedVersion()).isFalse();
        assertThat(pom.dependencies().get(0).version()).isNull();
    }

    @Test
    void resolvesPropertyPlaceholder() throws Exception {
        ParsedPom pom = parse("""
                <project>
                  <groupId>g</groupId><artifactId>a</artifactId><version>1</version>
                  <properties>
                    <jackson.version>2.17.1</jackson.version>
                  </properties>
                  <dependencies>
                    <dependency>
                      <groupId>com.fasterxml.jackson.core</groupId>
                      <artifactId>jackson-databind</artifactId>
                      <version>${jackson.version}</version>
                    </dependency>
                  </dependencies>
                </project>
                """);
        assertThat(pom.dependencies().get(0).version()).isEqualTo("2.17.1");
    }

    @Test
    void detectsTestScope() throws Exception {
        ParsedPom pom = parse("""
                <project>
                  <groupId>g</groupId><artifactId>a</artifactId><version>1</version>
                  <dependencies>
                    <dependency>
                      <groupId>org.junit.jupiter</groupId>
                      <artifactId>junit-jupiter</artifactId>
                      <version>5.9.0</version>
                      <scope>test</scope>
                    </dependency>
                  </dependencies>
                </project>
                """);
        assertThat(pom.dependencies().get(0).isTestScope()).isTrue();
    }

    @Test
    void detectsExistingGuardianUsage() throws Exception {
        ParsedPom pom = parse("""
                <project>
                  <groupId>g</groupId><artifactId>a</artifactId><version>1</version>
                  <dependencies>
                    <dependency>
                      <groupId>io.github.maven-guardian</groupId>
                      <artifactId>starter-rest-service</artifactId>
                      <version>1.0.0</version>
                      <type>pom</type>
                    </dependency>
                  </dependencies>
                </project>
                """);
        assertThat(pom.alreadyUsesGuardian()).isTrue();
    }

    @Test
    void throwsOnInvalidXml() {
        assertThatThrownBy(() -> parse("<not-closed"))
                .isInstanceOf(PomParser.PomParseException.class);
    }

    private ParsedPom parse(String xml) throws PomParser.PomParseException {
        return parser.parse(
                new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), DUMMY);
    }
}
