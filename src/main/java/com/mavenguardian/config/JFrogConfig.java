package com.mavenguardian.config;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

/**
 * JFrog Artifactory connection configuration.
 *
 * Resolution order (first non-blank value wins):
 *
 *  1. Environment variables  — JFROG_URL, JFROG_USERNAME, JFROG_PASSWORD,
 *                               JFROG_API_KEY, JFROG_ACCESS_TOKEN,
 *                               JFROG_REPO_KEY, JFROG_CONNECT_TIMEOUT_SEC,
 *                               JFROG_READ_TIMEOUT_SEC, JFROG_RETRY_MAX
 *  2. System properties      — jfrog.url, jfrog.username, etc.
 *  3. Config file            — ~/.guardian/jfrog-config.json
 *                              or path set by GUARDIAN_CONFIG_FILE env var
 *  4. Built-in defaults      — timeouts, retry count
 *
 * Auth priority (mutually exclusive — use ONE):
 *   accessToken  → Bearer token auth (recommended for JFrog Platform)
 *   apiKey       → X-JFrog-Art-Api header (legacy Artifactory)
 *   username + password → Basic auth (least preferred)
  * @author Nagaraja
 */
public class JFrogConfig {

    // ── Fields ────────────────────────────────────────────────────────

    private final String url;               // e.g. https://mycompany.jfrog.io/artifactory
    private final String username;          // for basic auth
    private final String password;          // for basic auth
    private final String apiKey;            // legacy X-JFrog-Art-Api
    private final String accessToken;       // Bearer token (preferred)
    private final String repoKey;           // e.g. "libs-release"
    private final int    connectTimeoutSec;
    private final int    readTimeoutSec;
    private final int    retryMax;
    private final boolean verifySSL;

    private JFrogConfig(Builder b) {
        this.url               = b.url;
        this.username          = b.username;
        this.password          = b.password;
        this.apiKey            = b.apiKey;
        this.accessToken       = b.accessToken;
        this.repoKey           = b.repoKey;
        this.connectTimeoutSec = b.connectTimeoutSec;
        this.readTimeoutSec    = b.readTimeoutSec;
        this.retryMax          = b.retryMax;
        this.verifySSL         = b.verifySSL;
    }

    // ── Accessors ─────────────────────────────────────────────────────

    public String url()               { return url; }
    public String username()          { return username; }
    public String password()          { return password; }
    public String apiKey()            { return apiKey; }
    public String accessToken()       { return accessToken; }
    public String repoKey()           { return repoKey; }
    public int    connectTimeoutSec() { return connectTimeoutSec; }
    public int    readTimeoutSec()    { return readTimeoutSec; }
    public int    retryMax()          { return retryMax; }
    public boolean verifySSL()        { return verifySSL; }

    public boolean hasAccessToken()   { return accessToken != null && !accessToken.isBlank(); }
    public boolean hasApiKey()        { return apiKey != null && !apiKey.isBlank(); }
    public boolean hasBasicAuth()     { return username != null && !username.isBlank()
                                              && password != null && !password.isBlank(); }

    /** Returns a redacted string safe for logging. */
    public String toRedactedString() {
        String auth = hasAccessToken() ? "accessToken=***"
                    : hasApiKey()      ? "apiKey=***"
                    : hasBasicAuth()   ? "user=" + username + ",pass=***"
                    : "NO AUTH";
        return "JFrogConfig{url=" + url + ", repo=" + repoKey
                + ", " + auth
                + ", timeouts=" + connectTimeoutSec + "/" + readTimeoutSec + "s"
                + ", retryMax=" + retryMax
                + ", verifySSL=" + verifySSL + "}";
    }

    // ── Factory: load from all sources ────────────────────────────────

    /**
     * Loads configuration from env vars → system props → config file → defaults.
     * Throws if the minimum required fields (url, repoKey, any auth) are absent.
     */
    public static JFrogConfig load() {
        ConfigFile file = loadConfigFile();
        Builder b = new Builder();

        b.url          = resolve("JFROG_URL",          "jfrog.url",           file.url);
        b.username     = resolve("JFROG_USERNAME",     "jfrog.username",      file.username);
        b.password     = resolve("JFROG_PASSWORD",     "jfrog.password",      file.password);
        b.apiKey       = resolve("JFROG_API_KEY",      "jfrog.apiKey",        file.apiKey);
        b.accessToken  = resolve("JFROG_ACCESS_TOKEN", "jfrog.accessToken",   file.accessToken);
        b.repoKey      = resolve("JFROG_REPO_KEY",     "jfrog.repoKey",       file.repoKey);
        b.verifySSL    = !"false".equalsIgnoreCase(
                           resolve("JFROG_VERIFY_SSL", "jfrog.verifySSL",
                                   file.verifySSL != null ? file.verifySSL.toString() : null));

        // Timeouts with defaults
        b.connectTimeoutSec = resolveInt("JFROG_CONNECT_TIMEOUT_SEC",
                "jfrog.connectTimeoutSec", file.connectTimeoutSec, 10);
        b.readTimeoutSec    = resolveInt("JFROG_READ_TIMEOUT_SEC",
                "jfrog.readTimeoutSec", file.readTimeoutSec, 30);
        b.retryMax          = resolveInt("JFROG_RETRY_MAX",
                "jfrog.retryMax", file.retryMax, 3);

        validate(b);
        return new JFrogConfig(b);
    }

    /**
     * Loads configuration with all fields supplied explicitly (useful for tests
     * and programmatic usage where env vars aren't available).
     */
    public static JFrogConfig of(String url, String repoKey, String accessToken) {
        Builder b = new Builder();
        b.url         = url;
        b.repoKey     = repoKey;
        b.accessToken = accessToken;
        validate(b);
        return new JFrogConfig(b);
    }

    // ── Validation ────────────────────────────────────────────────────

    private static void validate(Builder b) {
        if (blank(b.url)) {
            throw new JFrogConfigException(
                    "JFrog URL is required. Set JFROG_URL env var or jfrog.url system property.\n"
                    + "Example: JFROG_URL=https://mycompany.jfrog.io/artifactory");
        }
        if (blank(b.repoKey)) {
            throw new JFrogConfigException(
                    "JFrog repository key is required. Set JFROG_REPO_KEY env var.\n"
                    + "Example: JFROG_REPO_KEY=libs-release");
        }
        if (blank(b.accessToken) && blank(b.apiKey)
                && (blank(b.username) || blank(b.password))) {
            throw new JFrogConfigException(
                    "JFrog authentication is required. Set one of:\n"
                    + "  JFROG_ACCESS_TOKEN  (recommended — JFrog Platform Bearer token)\n"
                    + "  JFROG_API_KEY       (legacy Artifactory API key)\n"
                    + "  JFROG_USERNAME + JFROG_PASSWORD  (basic auth)");
        }
    }

    // ── Config file ───────────────────────────────────────────────────

    private static ConfigFile loadConfigFile() {
        Path configPath = resolveConfigFilePath();
        if (configPath == null || !Files.exists(configPath)) return new ConfigFile();
        try {
            return new ObjectMapper().readValue(configPath.toFile(), ConfigFile.class);
        } catch (IOException e) {
            System.err.println("[Guardian] Warning: could not read config file "
                    + configPath + ": " + e.getMessage());
            return new ConfigFile();
        }
    }

    private static Path resolveConfigFilePath() {
        String custom = System.getenv("GUARDIAN_CONFIG_FILE");
        if (custom != null && !custom.isBlank()) return Paths.get(custom);
        String home = System.getProperty("user.home");
        if (home != null) return Paths.get(home, ".guardian", "jfrog-config.json");
        return null;
    }

    // ── Resolution helpers ────────────────────────────────────────────

    private static String resolve(String envKey, String sysPropKey, String fileValue) {
        return Optional.ofNullable(System.getenv(envKey)).filter(s -> !s.isBlank())
                .or(() -> Optional.ofNullable(System.getProperty(sysPropKey)).filter(s -> !s.isBlank()))
                .or(() -> Optional.ofNullable(fileValue).filter(s -> !s.isBlank()))
                .orElse(null);
    }

    private static int resolveInt(String envKey, String sysPropKey, Integer fileValue, int defaultVal) {
        String s = resolve(envKey, sysPropKey, fileValue != null ? fileValue.toString() : null);
        if (s == null) return defaultVal;
        try { return Integer.parseInt(s.trim()); }
        catch (NumberFormatException e) { return defaultVal; }
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    // ── Builder ───────────────────────────────────────────────────────

    private static class Builder {
        String url, username, password, apiKey, accessToken, repoKey;
        int connectTimeoutSec = 10, readTimeoutSec = 30, retryMax = 3;
        boolean verifySSL = true;
    }

    // ── Config file shape ─────────────────────────────────────────────

    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class ConfigFile {
        public String  url;
        public String  username;
        public String  password;
        public String  apiKey;
        public String  accessToken;
        public String  repoKey;
        public Integer connectTimeoutSec;
        public Integer readTimeoutSec;
        public Integer retryMax;
        public Boolean verifySSL;
    }

    public static class JFrogConfigException extends RuntimeException {
        public JFrogConfigException(String message) { super(message); }
    }
}
