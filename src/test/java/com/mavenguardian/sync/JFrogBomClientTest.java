package com.mavenguardian.sync;

import com.mavenguardian.config.JFrogConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * @author Nagaraja
 */
class JFrogBomClientTest {

    @TempDir
    Path tmpDir;

    @Test
    void remotePath_buildsMavenLayoutPath() {
        assertThat(JFrogBomClient.remotePath("com.mycompany.guardian", "bom-data", "1.4.0"))
                .isEqualTo("com/mycompany/guardian/bom-data/1.4.0/bom-data-1.4.0.pom");
    }

    @Test
    void publish_rejectsMissingFile() {
        JFrogConfig config = JFrogConfig.of("https://x.jfrog.io/artifactory", "libs-release", "token");
        Path missing = tmpDir.resolve("does-not-exist.pom");

        try (JFrogBomClient client = new JFrogBomClient(config)) {
            assertThatThrownBy(() -> client.publish(missing, "com.example", "my-bom", "1.0.0"))
                    .isInstanceOf(JFrogBomClient.BomException.class)
                    .hasMessageContaining("Cannot read BOM file");
        }
    }

    @Test
    void bomCoordinates_exposesPublishedLocation() {
        var coords = new JFrogBomClient.BomCoordinates(
                "com.example", "my-bom", "1.0.0", "https://x.jfrog.io/artifactory/libs-release/com/example/my-bom/1.0.0/my-bom-1.0.0.pom");

        assertThat(coords.groupId()).isEqualTo("com.example");
        assertThat(coords.artifactId()).isEqualTo("my-bom");
        assertThat(coords.version()).isEqualTo("1.0.0");
        assertThat(coords.url()).contains("/com/example/my-bom/1.0.0/my-bom-1.0.0.pom");
    }
}
