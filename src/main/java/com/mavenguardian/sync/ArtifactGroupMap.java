package com.mavenguardian.sync;

import java.util.Map;

/**
 * Complete mapping of artifactId → groupId for all artifacts tracked by Guardian.
 *
 * This is needed so the sync client can construct the correct Artifactory
 * storage path: groupId (dots→slashes) / artifactId / version /
 *
 * Maintained alongside guardian-knowledge-base.json.
 * When a new artifact is added to the knowledge base, add it here too.
  * @author Nagaraja
 */
public final class ArtifactGroupMap {

    private ArtifactGroupMap() {}

    public static final Map<String, String> MAP = Map.ofEntries(
            // ── Spring Boot ──────────────────────────────────────────
            Map.entry("spring-boot-dependencies",            "org.springframework.boot"),
            Map.entry("spring-boot-starter-web",             "org.springframework.boot"),
            Map.entry("spring-boot-starter-security",        "org.springframework.boot"),
            Map.entry("spring-boot-starter-data-jpa",        "org.springframework.boot"),
            Map.entry("spring-boot-starter-batch",           "org.springframework.boot"),
            Map.entry("spring-boot-starter-validation",      "org.springframework.boot"),
            Map.entry("spring-boot-starter-actuator",        "org.springframework.boot"),
            Map.entry("spring-boot-starter-test",            "org.springframework.boot"),
            Map.entry("spring-cloud-dependencies",           "org.springframework.cloud"),
            Map.entry("spring-kafka",                        "org.springframework.kafka"),
            Map.entry("spring-kafka-test",                   "org.springframework.kafka"),
            Map.entry("spring-batch-test",                   "org.springframework.batch"),
            Map.entry("spring-security-test",                "org.springframework.security"),
            Map.entry("spring-security-core",                "org.springframework.security"),
            Map.entry("spring-security-web",                 "org.springframework.security"),
            Map.entry("spring-security-config",              "org.springframework.security"),

            // ── Web / HTTP ───────────────────────────────────────────
            Map.entry("jakarta.servlet-api",                 "jakarta.servlet"),
            Map.entry("jakarta.validation-api",              "jakarta.validation"),
            Map.entry("okhttp",                              "com.squareup.okhttp3"),
            Map.entry("httpclient5",                         "org.apache.httpcomponents.client5"),
            Map.entry("feign-core",                          "io.github.openfeign"),
            Map.entry("feign-jackson",                       "io.github.openfeign"),
            Map.entry("resilience4j-spring-boot3",           "io.github.resilience4j"),
            Map.entry("resilience4j-circuitbreaker",         "io.github.resilience4j"),
            Map.entry("springdoc-openapi-starter-webmvc-ui", "org.springdoc"),

            // ── Database ─────────────────────────────────────────────
            Map.entry("postgresql",                          "org.postgresql"),
            Map.entry("mysql-connector-j",                   "com.mysql"),
            Map.entry("mssql-jdbc",                          "com.microsoft.sqlserver"),
            Map.entry("HikariCP",                            "com.zaxxer"),
            Map.entry("hibernate-core",                      "org.hibernate.orm"),
            Map.entry("mybatis",                             "org.mybatis"),
            Map.entry("mybatis-spring",                      "org.mybatis"),
            Map.entry("jooq",                                "org.jooq"),
            Map.entry("querydsl-jpa",                        "com.querydsl"),
            Map.entry("flyway-core",                         "org.flywaydb"),
            Map.entry("flyway-database-postgresql",          "org.flywaydb"),
            Map.entry("liquibase-core",                      "org.liquibase"),
            Map.entry("redisson",                            "org.redisson"),
            Map.entry("caffeine",                            "com.github.ben-manes.caffeine"),
            Map.entry("ehcache",                             "org.ehcache"),
            Map.entry("kafka-clients",                       "org.apache.kafka"),
            Map.entry("amqp-client",                         "com.rabbitmq"),
            Map.entry("mongodb-driver-sync",                 "org.mongodb"),
            Map.entry("elasticsearch-java",                  "co.elastic.clients"),

            // ── Security ─────────────────────────────────────────────
            Map.entry("nimbus-jose-jwt",                     "com.nimbusds"),
            Map.entry("java-jwt",                            "com.auth0"),
            Map.entry("oauth2-oidc-sdk",                     "com.nimbusds"),
            Map.entry("bcprov-jdk18on",                      "org.bouncycastle"),
            Map.entry("bcpkix-jdk18on",                      "org.bouncycastle"),
            Map.entry("tink",                                "com.google.crypto.tink"),
            Map.entry("owasp-java-html-sanitizer",           "com.googlecode.owasp-java-html-sanitizer"),

            // ── Utils ────────────────────────────────────────────────
            Map.entry("jackson-databind",                    "com.fasterxml.jackson.core"),
            Map.entry("jackson-core",                        "com.fasterxml.jackson.core"),
            Map.entry("jackson-annotations",                 "com.fasterxml.jackson.core"),
            Map.entry("jackson-datatype-jsr310",             "com.fasterxml.jackson.datatype"),
            Map.entry("jackson-datatype-jdk8",               "com.fasterxml.jackson.datatype"),
            Map.entry("jackson-module-kotlin",               "com.fasterxml.jackson.module"),
            Map.entry("gson",                                "com.google.code.gson"),
            Map.entry("json-path",                           "com.jayway.jsonpath"),
            Map.entry("guava",                               "com.google.guava"),
            Map.entry("commons-lang3",                       "org.apache.commons"),
            Map.entry("commons-io",                          "commons-io"),
            Map.entry("commons-codec",                       "commons-codec"),
            Map.entry("commons-collections4",                "org.apache.commons"),
            Map.entry("commons-compress",                    "org.apache.commons"),
            Map.entry("commons-text",                        "org.apache.commons"),
            Map.entry("lombok",                              "org.projectlombok"),
            Map.entry("mapstruct",                           "org.mapstruct"),
            Map.entry("mapstruct-processor",                 "org.mapstruct"),
            Map.entry("protobuf-java",                       "com.google.protobuf"),
            Map.entry("avro",                                "org.apache.avro"),
            Map.entry("freemarker",                          "org.freemarker"),
            Map.entry("thymeleaf",                           "org.thymeleaf"),
            Map.entry("hibernate-validator",                 "org.hibernate.validator"),

            // ── Observability ────────────────────────────────────────
            Map.entry("slf4j-api",                           "org.slf4j"),
            Map.entry("jcl-over-slf4j",                      "org.slf4j"),
            Map.entry("jul-to-slf4j",                        "org.slf4j"),
            Map.entry("logback-classic",                     "ch.qos.logback"),
            Map.entry("logback-core",                        "ch.qos.logback"),
            Map.entry("log4j-core",                          "org.apache.logging.log4j"),
            Map.entry("log4j-api",                           "org.apache.logging.log4j"),
            Map.entry("log4j-to-slf4j",                      "org.apache.logging.log4j"),
            Map.entry("logstash-logback-encoder",            "net.logstash.logback"),
            Map.entry("micrometer-core",                     "io.micrometer"),
            Map.entry("micrometer-registry-prometheus",      "io.micrometer"),
            Map.entry("micrometer-tracing-bridge-otel",      "io.micrometer"),
            Map.entry("opentelemetry-api",                   "io.opentelemetry"),
            Map.entry("opentelemetry-sdk",                   "io.opentelemetry"),

            // ── Testing ──────────────────────────────────────────────
            Map.entry("junit-jupiter",                       "org.junit.jupiter"),
            Map.entry("junit-jupiter-api",                   "org.junit.jupiter"),
            Map.entry("junit-jupiter-engine",                "org.junit.jupiter"),
            Map.entry("junit-jupiter-params",                "org.junit.jupiter"),
            Map.entry("mockito-core",                        "org.mockito"),
            Map.entry("mockito-junit-jupiter",               "org.mockito"),
            Map.entry("assertj-core",                        "org.assertj"),
            Map.entry("testcontainers",                      "org.testcontainers"),
            Map.entry("testcontainers-postgresql",           "org.testcontainers"),
            Map.entry("testcontainers-kafka",                "org.testcontainers"),
            Map.entry("wiremock",                            "org.wiremock"),
            Map.entry("awaitility",                          "org.awaitility"),
            Map.entry("cucumber-java",                       "io.cucumber"),
            Map.entry("cucumber-junit-platform-engine",      "io.cucumber"),
            Map.entry("rest-assured",                        "io.rest-assured")
    );
}
