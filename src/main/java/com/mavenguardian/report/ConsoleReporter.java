package com.mavenguardian.report;

import com.mavenguardian.model.AnalysisResult;
import com.mavenguardian.model.AnalysisResult.*;
import com.mavenguardian.model.PreservedSections;
import org.fusesource.jansi.Ansi;
import org.fusesource.jansi.AnsiConsole;

import java.util.*;
import java.util.stream.Collectors;

import static org.fusesource.jansi.Ansi.Color.*;
import static org.fusesource.jansi.Ansi.ansi;

/**
 * Renders a rich, coloured analysis report to the terminal.
 *
 * Colour scheme:
 *   GREEN  = up-to-date / managed / clean
 *   YELLOW = warnings (unmanaged deps, hardcoded versions)
 *   RED    = outdated / needs action
 *   CYAN   = informational labels
 *   WHITE  = neutral content
  * @author Nagaraja
 */
public class ConsoleReporter {

    private final boolean colorsEnabled;

    public ConsoleReporter(boolean colorsEnabled) {
        this.colorsEnabled = colorsEnabled;
        if (colorsEnabled) AnsiConsole.systemInstall();
    }

    public void printReport(AnalysisResult result) {
        printHeader(result);
        printSummaryMetrics(result);
        printDependencyTable(result);
        printPreservationSummary(result);
        printRecommendation(result);
        printNextSteps(result);
    }

    // ── Sections ─────────────────────────────────────────────────────

    private void printHeader(AnalysisResult result) {
        println("");
        printLine('═', 70);
        println(bold("  🛡  Maven Guardian — POM Analysis Report"));
        println("  Project : " + cyan(result.pom().displayName()));
        println("  File    : " + dim(result.pom().sourceFile().toAbsolutePath().toString()));
        if (result.pom().alreadyUsesGuardian()) {
            println("  Status  : " + green("✔ Already uses Maven Guardian"));
        }
        printLine('═', 70);
        println("");
    }

    private void printSummaryMetrics(AnalysisResult result) {
        println(bold("  Summary"));
        println(dim("  ─────────────────────────────────────────────────────────────"));
        printMetric("Total dependencies",     String.valueOf(result.totalDeps()),         WHITE);
        printMetric("Hardcoded versions",
                result.hardcodedVersions() > 0
                        ? result.hardcodedVersions() + "  ← these will be removed"
                        : "0  ✔ none",
                result.hardcodedVersions() > 0 ? YELLOW : GREEN);
        printMetric("Outdated versions",
                result.outdatedDeps() > 0
                        ? result.outdatedDeps() + "  ← Guardian will upgrade these"
                        : "0  ✔ none",
                result.outdatedDeps() > 0 ? RED : GREEN);
        printMetric("Managed by Guardian",
                result.managedByGuardian() + " / " + result.totalDeps(),
                result.managedByGuardian() == result.totalDeps() ? GREEN : YELLOW);
        printMetric("Not in Guardian",
                result.unmanagedDeps() > 0
                        ? result.unmanagedDeps() + "  ← keep <version> tags on these"
                        : "0  ✔ all covered",
                result.unmanagedDeps() > 0 ? YELLOW : GREEN);
        println("");
    }

    private void printDependencyTable(AnalysisResult result) {
        println(bold("  Dependency Analysis"));
        println(dim("  ─────────────────────────────────────────────────────────────"));

        // Group by owning BOM
        Map<String, List<EnrichedDependency>> grouped = result.enrichedDependencies().stream()
                .collect(Collectors.groupingBy(
                        e -> e.owningBom() != null ? e.owningBom() : "⚠ not in Guardian",
                        TreeMap::new,
                        Collectors.toList()
                ));

        String headerFmt = "  %-42s %-14s %-14s %s%n";
        for (Map.Entry<String, List<EnrichedDependency>> entry : grouped.entrySet()) {
            println("");
            println("  " + cyan(bold(entry.getKey())));
            printf(headerFmt,
                    dim("  artifact"),
                    dim("your version"),
                    dim("guardian ver"),
                    dim("action"));
            println(dim("  " + "─".repeat(68)));

            for (EnrichedDependency e : entry.getValue()) {
                String artifact = truncate(e.original().artifactId(), 40);
                String yourVer  = e.original().version() != null ? e.original().version() : "(inherited)";
                String guardVer = e.guardianVersion() != null ? e.guardianVersion() : "—";
                String action   = formatAction(e);

                String verColor = switch (e.versionStatus()) {
                    case OUTDATED  -> red(yourVer);
                    case CURRENT   -> green(yourVer);
                    case AHEAD     -> yellow(yourVer);
                    case INHERITED -> dim(yourVer);
                    case UNKNOWN   -> yellow(yourVer);
                };

                printf("  %-42s %-14s %-14s %s%n",
                        artifact, verColor, dim(guardVer), action);
            }
        }
        println("");
    }

    private void printRecommendation(AnalysisResult result) {
        printLine('─', 70);
        println("");
        println(bold("  Recommended Starter"));
        println("");
        println("  " + cyan(bold(result.recommendedStarter())));
        println("  " + dim(result.recommendedStarterDescription()));
        println("");
        println("  Import in your pom.xml:");
        println("");
        println(dim("    <dependencyManagement>"));
        println(dim("      <dependencies>"));
        println(dim("        <dependency>"));
        println(dim("          <groupId>") + "io.github.maven-guardian" + dim("</groupId>"));
        println(dim("          <artifactId>") + cyan(result.recommendedStarter()) + dim("</artifactId>"));
        println(dim("          <version>") + "1.0.0" + dim("</version>"));
        println(dim("          <type>pom</type>"));
        println(dim("          <scope>import</scope>"));
        println(dim("        </dependency>"));
        println(dim("      </dependencies>"));
        println(dim("    </dependencyManagement>"));
        println("");
    }

    private void printPreservationSummary(AnalysisResult result) {
        PreservedSections pres = result.pom().preserved();
        boolean anyPreserved = pres.hasSonarConfig()
                || pres.hasBuildConfig()
                || pres.hasProfiles()
                || !pres.dependencyExclusions().isEmpty()
                || !pres.customProperties().isEmpty();

        if (!anyPreserved) return;

        println(bold("  Preserved Sections"));
        println(dim("  ─────────────────────────────────────────────────────────────"));
        println(dim("  These are carried verbatim into the migrated POM — nothing lost."));
        println("");

        if (pres.hasSonarConfig()) {
            String keys = String.join(", ", pres.sonarPropertyKeys());
            println("  " + green("✔") + " Sonar config   "
                    + dim(pres.sonarPropertyKeys().size() + " propertie(s):")
                    + "  " + dim(truncate(keys, 40)));
        }
        pres.toolPropertyPrefixesFound().stream()
                .filter(p -> !p.equals("sonar."))
                .forEach(prefix -> {
                    long count = pres.customProperties().keySet().stream()
                            .filter(k -> k.startsWith(prefix)).count();
                    if (count > 0)
                        println("  " + green("✔") + " " + padRight(prefix + "* props", 16)
                                + dim(count + " propertie(s) preserved"));
                });
        if (pres.hasBuildConfig()) {
            println("  " + green("✔") + " Build section  " + dim("plugins and configuration preserved verbatim"));
        }
        if (pres.hasProfiles()) {
            println("  " + green("✔") + " Profiles       "
                    + dim(pres.profilesXml().size() + " profile(s) preserved verbatim"));
        }
        if (!pres.dependencyExclusions().isEmpty()) {
            println("  " + green("✔") + " Dep exclusions "
                    + dim(pres.dependencyExclusions().size() + " dep(s) have <exclusions> re-attached"));
        }
        if (pres.scmXml() != null) {
            println("  " + green("✔") + " SCM            " + dim("preserved"));
        }
        if (!pres.versionProperties().isEmpty()) {
            println("  " + yellow("↓") + " Version props  "
                    + dim(pres.versionProperties().size()
                    + " stripped — Guardian BOMs replace these"));
        }
        println("");
    }

    private String padRight(String s, int width) {
        return s.length() >= width ? s : s + " ".repeat(width - s.length());
    }

    private void printNextSteps(AnalysisResult result) {
        printLine('─', 70);
        println("");
        println(bold("  Next Steps"));
        println("");

        int step = 1;
        println("  " + cyan(step++ + ".") + " Run the migrate command to generate your new pom.xml:");
        println(dim("       guardian-analyzer migrate path/to/pom.xml"));
        println("");

        if (result.outdatedDeps() > 0) {
            println("  " + cyan(step++ + ".") + " " + red(result.outdatedDeps() + " outdated deps")
                    + " will be upgraded automatically by the migration.");
            println("");
        }

        if (result.unmanagedDeps() > 0) {
            println("  " + cyan(step++ + ".") + " " + yellow(result.unmanagedDeps() + " unmanaged deps")
                    + " — Guardian keeps their <version> tags as-is.");
            println("       Consider opening a PR to add them to Maven Guardian.");
            println("");
        }

        println("  " + cyan(step + ".") + " After migrating, run:");
        println(dim("       mvn dependency:tree   # verify resolved versions"));
        println(dim("       mvn test              # confirm nothing broke"));
        println("");
        printLine('═', 70);
        println("");
    }

    // ── Formatting helpers ────────────────────────────────────────────

    private String formatAction(EnrichedDependency e) {
        return switch (e.migrationAction()) {
            case REMOVE_VERSION -> e.versionStatus() == VersionStatus.OUTDATED
                    ? red("⬆ upgrade + remove version")
                    : green("✔ remove version");
            case KEEP_VERSION   -> yellow("⚠ keep version (unmanaged)");
            case NO_CHANGE      -> dim("— no change needed");
        };
    }

    private void printMetric(String label, String value, Ansi.Color color) {
        printf("  %-30s %s%n", dim(label + ":"), colorize(value, color));
    }

    private void printLine(char ch, int width) {
        println(dim(String.valueOf(ch).repeat(width)));
    }

    private String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }

    private void println(String s) { System.out.println(s); }
    private void printf(String fmt, Object... args) { System.out.printf(fmt, args); }

    // ── ANSI colour wrappers ─────────────────────────────────────────

    private String colorize(String s, Ansi.Color c) {
        if (!colorsEnabled) return s;
        return ansi().fg(c).a(s).reset().toString();
    }
    private String bold(String s)   { return colorsEnabled ? ansi().bold().a(s).reset().toString() : s; }
    private String dim(String s)    { return colorsEnabled ? ansi().fgBright(BLACK).a(s).reset().toString() : s; }
    private String green(String s)  { return colorize(s, GREEN);  }
    private String red(String s)    { return colorize(s, RED);    }
    private String yellow(String s) { return colorize(s, YELLOW); }
    private String cyan(String s)   { return colorize(s, CYAN);   }
}
