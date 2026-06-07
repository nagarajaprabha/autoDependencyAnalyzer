package com.mavenguardian.cli;

import com.mavenguardian.analyzer.DependencyAnalyzer;
import com.mavenguardian.config.JFrogConfig;
import com.mavenguardian.migrator.PomMigrator;
import com.mavenguardian.migrator.PomMigrator.MigrationMode;
import com.mavenguardian.model.AnalysisResult;
import com.mavenguardian.model.GuardianKnowledgeBase;
import com.mavenguardian.model.ParsedPom;
import com.mavenguardian.parser.PomParser;
import com.mavenguardian.report.ConsoleReporter;
import com.mavenguardian.sync.JFrogBomClient;
import com.mavenguardian.sync.KnowledgeBaseSync;
import picocli.CommandLine;
import picocli.CommandLine.*;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Guardian Analyzer CLI
 *
 * Commands:
 *   analyze   — analyse a pom.xml and print a report
 *   migrate   — generate a migrated pom.xml
 *   validate  — check if a pom.xml is already fully Guardian-managed
 *   batch     — scan an entire directory tree for pom.xml files
  * @author Nagaraja
 */
@Command(
        name = "guardian-analyzer",
        mixinStandardHelpOptions = true,
        version = "1.0.0",
        description = {
                "",
                "  @|bold,cyan 🛡  Maven Guardian Analyzer|@",
                "",
                "  Analyzes pom.xml files, detects outdated/unmanaged dependencies,",
                "  and migrates projects to Maven Guardian starters and BOMs.",
                ""
        },
        subcommands = {
                GuardianCli.AnalyzeCommand.class,
                GuardianCli.MigrateCommand.class,
                GuardianCli.ValidateCommand.class,
                GuardianCli.BatchCommand.class,
                GuardianCli.SyncCommand.class,
                GuardianCli.BomCommand.class,
                CommandLine.HelpCommand.class
        }
)
public class GuardianCli implements Callable<Integer> {

    // Shared resources — KB loaded with best available source (cache → bundled)
    static final GuardianKnowledgeBase KB =
            GuardianKnowledgeBase.loadBest(KnowledgeBaseSync.DEFAULT_CACHE_PATH, 24);
    static final PomParser         PARSER   = new PomParser();
    static final DependencyAnalyzer ANALYZER = new DependencyAnalyzer(KB);
    static final PomMigrator       MIGRATOR  = new PomMigrator();

    @Override
    public Integer call() {
        CommandLine.usage(this, System.out);
        return 0;
    }

    public static void main(String[] args) {
        int exitCode = new CommandLine(new GuardianCli())
                .setColorScheme(CommandLine.Help.defaultColorScheme(CommandLine.Help.Ansi.AUTO))
                .execute(args);
        System.exit(exitCode);
    }

    // ════════════════════════════════════════════════════════════════
    // ANALYZE command
    // ════════════════════════════════════════════════════════════════

    @Command(name = "analyze",
             description = "Analyze a pom.xml and print a dependency report.",
             mixinStandardHelpOptions = true)
    static class AnalyzeCommand implements Callable<Integer> {

        @Parameters(index = "0", description = "Path to pom.xml", defaultValue = "pom.xml")
        private Path pomPath;

        @Option(names = "--no-color", description = "Disable coloured output")
        private boolean noColor;

        @Override
        public Integer call() {
            try {
                ParsedPom pom = PARSER.parse(pomPath);
                AnalysisResult result = ANALYZER.analyze(pom);
                new ConsoleReporter(!noColor).printReport(result);
                // Exit code 1 if there are outdated or unmanaged deps (useful in CI)
                return result.outdatedDeps() > 0 || result.unmanagedDeps() > 0 ? 1 : 0;
            } catch (PomParser.PomParseException e) {
                System.err.println("✗ Parse error: " + e.getMessage());
                return 2;
            }
        }
    }

    // ════════════════════════════════════════════════════════════════
    // MIGRATE command
    // ════════════════════════════════════════════════════════════════

    @Command(name = "migrate",
             description = "Generate a migrated pom.xml integrated with Maven Guardian.",
             mixinStandardHelpOptions = true)
    static class MigrateCommand implements Callable<Integer> {

        @Parameters(index = "0", description = "Path to pom.xml", defaultValue = "pom.xml")
        private Path pomPath;

        @Option(names = {"-o", "--output"},
                description = "Output path for migrated POM (default: pom.xml.guardian)")
        private Path outputPath;

        @Option(names = "--mode",
                description = "Migration mode: STARTER (default) or RAW_BOMS",
                defaultValue = "STARTER")
        private MigrationMode mode;

        @Option(names = "--overwrite",
                description = "Overwrite the original pom.xml (creates pom.xml.bak backup first)")
        private boolean overwrite;

        @Option(names = "--no-color", description = "Disable coloured output")
        private boolean noColor;

        @Override
        public Integer call() {
            try {
                ParsedPom pom     = PARSER.parse(pomPath);
                AnalysisResult result = ANALYZER.analyze(pom);

                // Print analysis first
                new ConsoleReporter(!noColor).printReport(result);

                // Determine output path
                Path out;
                if (overwrite) {
                    // Backup original
                    Path backup = pomPath.resolveSibling(pomPath.getFileName() + ".bak");
                    Files.copy(pomPath, backup, StandardCopyOption.REPLACE_EXISTING);
                    System.out.println("  ✔ Backup created: " + backup);
                    out = pomPath;
                } else {
                    out = outputPath != null ? outputPath
                            : pomPath.resolveSibling(pomPath.getFileName() + ".guardian");
                }

                String migratedXml = MIGRATOR.migrate(result, mode);
                Files.writeString(out, migratedXml);

                System.out.println("\n  ✔ Migrated POM written to: " + out.toAbsolutePath());
                System.out.println("    Mode: " + mode);
                System.out.println("    Starter: " + result.recommendedStarter());
                System.out.println("    Versions removed: " + result.versionlessAfterMigration());
                System.out.println("    Outdated upgraded: " + result.outdatedDeps());
                System.out.println();

                return 0;
            } catch (PomParser.PomParseException e) {
                System.err.println("✗ Parse error: " + e.getMessage());
                return 2;
            } catch (IOException e) {
                System.err.println("✗ IO error: " + e.getMessage());
                return 3;
            }
        }
    }

    // ════════════════════════════════════════════════════════════════
    // VALIDATE command — CI-friendly, exit 0 = fully managed
    // ════════════════════════════════════════════════════════════════

    @Command(name = "validate",
             description = "Validate that a pom.xml is fully managed by Maven Guardian. Exit 0 = clean.",
             mixinStandardHelpOptions = true)
    static class ValidateCommand implements Callable<Integer> {

        @Parameters(index = "0", description = "Path to pom.xml", defaultValue = "pom.xml")
        private Path pomPath;

        @Option(names = "--strict",
                description = "Fail if any hardcoded versions remain (even if up-to-date)")
        private boolean strict;

        @Override
        public Integer call() {
            try {
                ParsedPom pom = PARSER.parse(pomPath);
                AnalysisResult result = ANALYZER.analyze(pom);

                boolean hasIssues = result.outdatedDeps() > 0
                        || result.unmanagedDeps() > 0
                        || (strict && result.hardcodedVersions() > 0);

                if (hasIssues) {
                    System.err.printf("✗ %s — issues found:%n", pomPath);
                    if (result.outdatedDeps() > 0)
                        System.err.printf("    %d outdated version(s)%n", result.outdatedDeps());
                    if (result.unmanagedDeps() > 0)
                        System.err.printf("    %d unmanaged dep(s) with hardcoded versions%n", result.unmanagedDeps());
                    if (strict && result.hardcodedVersions() > 0)
                        System.err.printf("    %d hardcoded version(s) (--strict mode)%n", result.hardcodedVersions());
                    System.err.println("  Run: guardian-analyzer migrate " + pomPath);
                    return 1;
                }

                System.out.printf("✔ %s — fully managed by Maven Guardian (Guardian v%s)%n",
                        pomPath, KB.guardianVersion());
                return 0;

            } catch (PomParser.PomParseException e) {
                System.err.println("✗ Parse error: " + e.getMessage());
                return 2;
            }
        }
    }

    // ════════════════════════════════════════════════════════════════
    // BATCH command — scan entire project trees
    // ════════════════════════════════════════════════════════════════

    @Command(name = "batch",
             description = "Scan a directory tree, analyze every pom.xml found.",
             mixinStandardHelpOptions = true)
    static class BatchCommand implements Callable<Integer> {

        @Parameters(index = "0", description = "Root directory to scan", defaultValue = ".")
        private Path rootDir;

        @Option(names = {"-m", "--migrate"},
                description = "Also generate migrated POMs alongside each original")
        private boolean migrate;

        @Option(names = "--no-color", description = "Disable coloured output")
        private boolean noColor;

        @Override
        public Integer call() {
            List<Path> pomFiles = findPomFiles(rootDir);
            if (pomFiles.isEmpty()) {
                System.out.println("No pom.xml files found under: " + rootDir);
                return 0;
            }

            System.out.printf("%n🛡  Maven Guardian Batch Scan — found %d pom.xml files%n%n",
                    pomFiles.size());

            int totalOutdated  = 0;
            int totalUnmanaged = 0;
            int totalDeps      = 0;
            int errors         = 0;

            for (Path pomPath : pomFiles) {
                try {
                    ParsedPom pom     = PARSER.parse(pomPath);
                    AnalysisResult result = ANALYZER.analyze(pom);

                    totalDeps      += result.totalDeps();
                    totalOutdated  += result.outdatedDeps();
                    totalUnmanaged += result.unmanagedDeps();

                    String icon = result.outdatedDeps() > 0 ? "✗" : result.unmanagedDeps() > 0 ? "⚠" : "✔";
                    System.out.printf("  %s  %-50s  deps:%-4d  outdated:%-3d  unmanaged:%-3d  → %s%n",
                            icon,
                            truncatePath(pomPath, rootDir, 50),
                            result.totalDeps(),
                            result.outdatedDeps(),
                            result.unmanagedDeps(),
                            result.recommendedStarter());

                    if (migrate) {
                        String xml = MIGRATOR.migrate(result, MigrationMode.STARTER);
                        Path out = pomPath.resolveSibling(pomPath.getFileName() + ".guardian");
                        Files.writeString(out, xml);
                        System.out.printf("       → migrated POM: %s%n", out);
                    }

                } catch (PomParser.PomParseException | IOException e) {
                    System.err.printf("  ✗  ERROR  %s  — %s%n", pomPath, e.getMessage());
                    errors++;
                }
            }

            System.out.printf("%n  ─────────────────────────────────────────────────%n");
            System.out.printf("  Scanned : %d pom.xml files%n", pomFiles.size());
            System.out.printf("  Total deps    : %d%n", totalDeps);
            System.out.printf("  Outdated      : %d%n", totalOutdated);
            System.out.printf("  Unmanaged     : %d%n", totalUnmanaged);
            System.out.printf("  Parse errors  : %d%n", errors);
            System.out.println();

            return (totalOutdated > 0 || errors > 0) ? 1 : 0;
        }

        private List<Path> findPomFiles(Path root) {
            List<Path> found = new ArrayList<>();
            try {
                Files.walkFileTree(root, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if ("pom.xml".equals(file.getFileName().toString())) {
                            found.add(file);
                        }
                        return FileVisitResult.CONTINUE;
                    }
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        // Skip hidden dirs and common non-source dirs
                        String name = dir.getFileName().toString();
                        if (name.startsWith(".") || name.equals("target") || name.equals("node_modules")) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException e) {
                System.err.println("Error scanning directory: " + e.getMessage());
            }
            return found;
        }

        private String truncatePath(Path full, Path root, int max) {
            String rel = root.relativize(full).toString();
            return rel.length() > max ? "…" + rel.substring(rel.length() - max + 1) : rel;
        }
    }

    // ════════════════════════════════════════════════════════════════
    // SYNC command — pull latest versions from JFrog Artifactory
    // ════════════════════════════════════════════════════════════════

    @Command(name = "sync",
             description = {
                "Sync the knowledge base with JFrog Artifactory.",
                "",
                "Required env vars:",
                "  JFROG_URL           https://company.jfrog.io/artifactory",
                "  JFROG_REPO_KEY      libs-release",
                "",
                "Auth — set ONE of:",
                "  JFROG_ACCESS_TOKEN  (recommended)",
                "  JFROG_API_KEY",
                "  JFROG_USERNAME + JFROG_PASSWORD"
             },
             mixinStandardHelpOptions = true)
    static class SyncCommand implements Callable<Integer> {

        @Option(names = {"--url"},      description = "JFrog URL (overrides JFROG_URL)")
        private String url;

        @Option(names = {"--repo"},     description = "Repo key (overrides JFROG_REPO_KEY)")
        private String repoKey;

        @Option(names = {"--token"},    description = "Access token (overrides JFROG_ACCESS_TOKEN)")
        private String token;

        @Option(names = {"--cache"},    description = "Cache file path (default: ~/.guardian/knowledge-base-cache.json)")
        private Path cachePath;

        @Option(names = {"--dry-run"},  description = "Query JFrog but do not write the cache")
        private boolean dryRun;

        @Override
        public Integer call() {
            Path cache = cachePath != null ? cachePath : KnowledgeBaseSync.DEFAULT_CACHE_PATH;

            // CLI flags override env vars
            if (url     != null && !url.isBlank())     System.setProperty("jfrog.url",         url);
            if (repoKey != null && !repoKey.isBlank()) System.setProperty("jfrog.repoKey",     repoKey);
            if (token   != null && !token.isBlank())   System.setProperty("jfrog.accessToken", token);

            System.out.println();
            System.out.println("  🛡  Maven Guardian — JFrog Knowledge-Base Sync");
            System.out.println();

            JFrogConfig config;
            try {
                config = JFrogConfig.load();
            } catch (JFrogConfig.JFrogConfigException e) {
                System.err.println("✗ Configuration error:\n\n  " + e.getMessage() + "\n");
                return 2;
            }

            System.out.println("  Connecting to : " + config.url());
            System.out.println("  Repository    : " + config.repoKey());
            if (dryRun) System.out.println("  Mode          : DRY RUN (no cache written)");
            System.out.println();

            // For dry-run, sync to a temp file then discard
            Path effectiveCache = cache;
            if (dryRun) {
                try {
                    effectiveCache = Files.createTempFile("guardian-dry-", ".json");
                    effectiveCache.toFile().deleteOnExit();
                } catch (IOException e) {
                    System.err.println("✗ Cannot create temp file: " + e.getMessage());
                    return 3;
                }
            }

            KnowledgeBaseSync.SyncResult result =
                    new KnowledgeBaseSync(config, effectiveCache).sync();

            if (!result.success()) {
                System.err.println("✗ Sync failed: " + result.failureReason());
                return 1;
            }

            KnowledgeBaseSync.MergeReport r = result.mergeReport();
            System.out.println("  ── Results ───────────────────────────────────────────────");
            System.out.printf("  ✔ Updated    : %d versions%n", r.updated());
            System.out.printf("  = Current    : %d (already latest)%n", r.skipped());
            System.out.printf("  ? Not found  : %d (not in this JFrog repo)%n", r.notFound());
            System.out.println();

            if (!r.changes().isEmpty()) {
                System.out.println("  Version changes:");
                r.changes().forEach(c -> System.out.printf(
                        "    ⬆  %-44s %s  →  %s%n",
                        c.artifactId(), c.oldVersion(), c.newVersion()));
                System.out.println();
            }

            if (!dryRun) {
                System.out.println("  Cache written: " + cache);
                System.out.println("  Run 'guardian-analyzer analyze <pom.xml>' to use updated versions.");
            }
            System.out.println();
            return 0;
        }
    }

    // ════════════════════════════════════════════════════════════════
    // BOM command — publish/fetch BOM POM files to/from JFrog
    // ════════════════════════════════════════════════════════════════

    @Command(name = "bom",
             description = "Manage Guardian BOM (dependency-management POM) files in JFrog Artifactory.",
             mixinStandardHelpOptions = true,
             subcommands = {
                     GuardianCli.BomPublishCommand.class,
                     GuardianCli.BomFetchCommand.class
             })
    static class BomCommand implements Callable<Integer> {
        @Override
        public Integer call() {
            CommandLine.usage(this, System.out);
            return 0;
        }
    }

    @Command(name = "publish",
             description = "Upload a BOM POM file to JFrog Artifactory under Maven coordinates.",
             mixinStandardHelpOptions = true)
    static class BomPublishCommand implements Callable<Integer> {

        @Parameters(index = "0", description = "Path to the BOM pom.xml to publish")
        private Path bomFile;

        @Option(names = {"-g", "--group-id"}, required = true, description = "BOM groupId, e.g. com.mycompany.guardian")
        private String groupId;

        @Option(names = {"-a", "--artifact-id"}, required = true, description = "BOM artifactId, e.g. bom-data")
        private String artifactId;

        @Option(names = {"-v", "--bom-version"}, required = true, description = "BOM version to publish, e.g. 1.4.0")
        private String version;

        @Override
        public Integer call() {
            JFrogConfig config;
            try {
                config = JFrogConfig.load();
            } catch (JFrogConfig.JFrogConfigException e) {
                System.err.println("✗ Configuration error:\n\n  " + e.getMessage() + "\n");
                return 2;
            }

            try (JFrogBomClient client = new JFrogBomClient(config)) {
                JFrogBomClient.BomCoordinates coords = client.publish(bomFile, groupId, artifactId, version);
                System.out.printf("✔ Published BOM %s:%s:%s%n", coords.groupId(), coords.artifactId(), coords.version());
                System.out.println("  → " + coords.url());
                return 0;
            } catch (JFrogBomClient.BomException e) {
                System.err.println("✗ Publish failed: " + e.getMessage());
                return 1;
            }
        }
    }

    @Command(name = "fetch",
             description = "Download a BOM POM file from JFrog Artifactory to a local path.",
             mixinStandardHelpOptions = true)
    static class BomFetchCommand implements Callable<Integer> {

        @Option(names = {"-g", "--group-id"}, required = true, description = "BOM groupId, e.g. com.mycompany.guardian")
        private String groupId;

        @Option(names = {"-a", "--artifact-id"}, required = true, description = "BOM artifactId, e.g. bom-data")
        private String artifactId;

        @Option(names = {"-v", "--bom-version"}, required = true, description = "BOM version to fetch, e.g. 1.4.0")
        private String version;

        @Option(names = {"-o", "--output"}, required = true, description = "Destination path for the downloaded BOM")
        private Path output;

        @Override
        public Integer call() {
            JFrogConfig config;
            try {
                config = JFrogConfig.load();
            } catch (JFrogConfig.JFrogConfigException e) {
                System.err.println("✗ Configuration error:\n\n  " + e.getMessage() + "\n");
                return 2;
            }

            try (JFrogBomClient client = new JFrogBomClient(config)) {
                Path dest = client.fetch(groupId, artifactId, version, output);
                System.out.println("✔ Fetched BOM to: " + dest.toAbsolutePath());
                return 0;
            } catch (JFrogBomClient.BomException e) {
                System.err.println("✗ Fetch failed: " + e.getMessage());
                return 1;
            }
        }
    }
}
