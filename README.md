# 🛡️ Guardian Analyzer

> Standalone CLI tool that analyzes any `pom.xml`, detects outdated/unmanaged
> dependencies, and generates a fully migrated POM integrated with Maven Guardian.

---

## Build

```bash
cd guardian-analyzer
mvn package -q
# Produces: target/guardian-analyzer.jar  (fat jar, ~5MB)
```

## Commands

### `analyze` — inspect a pom.xml

```bash
java -jar guardian-analyzer.jar analyze path/to/pom.xml
```

Prints a colour-coded report showing:
- Every dependency with its current version vs Guardian's managed version
- Which ones are outdated, unmanaged, or already inherited
- The recommended Guardian starter
- Exact migration steps

Exit code 0 = all clean. Exit code 1 = issues found (useful in CI).

---

### `migrate` — generate a migrated pom.xml

```bash
# Write migrated POM to pom.xml.guardian (default)
java -jar guardian-analyzer.jar migrate path/to/pom.xml

# Overwrite original (creates pom.xml.bak backup first)
java -jar guardian-analyzer.jar migrate path/to/pom.xml --overwrite

# Write to a specific path
java -jar guardian-analyzer.jar migrate path/to/pom.xml -o path/to/output-pom.xml

# Use raw BOMs instead of a starter
java -jar guardian-analyzer.jar migrate path/to/pom.xml --mode RAW_BOMS
```

What the migrated POM contains:
- Guardian starter (or domain BOMs) in `<dependencyManagement>`
- All `<version>` tags removed from Guardian-managed dependencies
- Outdated dependencies automatically upgraded to Guardian versions
- Unmanaged dependencies preserved with their original `<version>` tags
- Inline comments explaining upgrades

---

### `validate` — CI gate

```bash
# In your CI pipeline — exit 0 = clean, exit 1 = needs migration
java -jar guardian-analyzer.jar validate path/to/pom.xml

# Strict mode — also fail if any hardcoded versions remain
java -jar guardian-analyzer.jar validate path/to/pom.xml --strict
```

---

### `batch` — scan an entire project tree

```bash
# Analyze every pom.xml under the current directory
java -jar guardian-analyzer.jar batch .

# Scan and also generate migrated POMs for all of them
java -jar guardian-analyzer.jar batch /path/to/org --migrate
```

Output:
```
🛡  Maven Guardian Batch Scan — found 12 pom.xml files

  ✔  services/order-service/pom.xml          deps:14   outdated:0    unmanaged:0    → starter-rest-service
  ✗  services/payment-service/pom.xml        deps:11   outdated:3    unmanaged:1    → starter-full-service
  ⚠  libs/common-utils/pom.xml               deps:6    outdated:0    unmanaged:2    → starter-library
  ...

  Scanned : 12 pom.xml files
  Total deps    : 147
  Outdated      : 7
  Unmanaged     : 4
  Parse errors  : 0
```

---

### `bom` — manage BOM files in JFrog Artifactory

```bash
# Publish a generated/migrated BOM POM as a Maven artifact
java -jar guardian-analyzer.jar bom publish path/to/pom.xml.guardian \
  --group-id com.mycompany.guardian --artifact-id order-service-bom --bom-version 1.4.0

# Fetch a BOM POM back down from JFrog
java -jar guardian-analyzer.jar bom fetch \
  --group-id com.mycompany.guardian --artifact-id order-service-bom --bom-version 1.4.0 \
  -o ./order-service-bom-1.4.0.pom
```

Both subcommands authenticate using the same `JFrogConfig` resolution as
`sync` (env vars → system properties → `~/.guardian/jfrog-config.json`),
and deploy/download artifacts at the standard Maven repository layout
`{repoKey}/{groupId-as-path}/{artifactId}/{version}/{artifactId}-{version}.pom`.

---

## CI Integration

```yaml
# GitHub Actions example
- name: Validate all POMs are Guardian-managed
  run: |
    find . -name "pom.xml" -not -path "*/target/*" | while read f; do
      java -jar tools/guardian-analyzer.jar validate "$f" || exit 1
    done
```

```yaml
# GitLab CI example
validate-boms:
  script:
    - java -jar guardian-analyzer.jar batch . 
  allow_failure: false
```

### Jenkins pipeline

The repo ships a declarative `Jenkinsfile` that accepts a list of git
repositories as a build parameter, runs `guardian-analyzer` against each
checkout, and — when migrating — can publish the resulting BOM POM to
JFrog Artifactory via `bom publish`.

Key parameters:
- `REPOSITORIES` — one git URL per line (or comma-separated)
- `ACTION` — `validate` | `analyze` | `migrate` | `batch`
- `PUBLISH_BOM` / `BOM_GROUP_ID` / `BOM_VERSION` — publish migrated BOMs to JFrog

It expects a Jenkins "Username with password" credential named
`jfrog-artifactory` (password = JFrog access token) when `PUBLISH_BOM` is enabled.

---

## How the Migration Works

Given this input:
```xml
<dependency>
  <groupId>org.postgresql</groupId>
  <artifactId>postgresql</artifactId>
  <version>42.5.4</version>   <!-- outdated -->
</dependency>
```

The migrated output:
```xml
<!-- ── bom-data ── -->
<dependency>
  <groupId>org.postgresql</groupId>
  <artifactId>postgresql</artifactId>
  <!-- ⬆ upgraded from 42.5.4 to 42.7.3 by Guardian -->
</dependency>
```

The `<version>` is removed because `bom-data` now manages it.
The upgrade comment tells the reviewer what changed.

---

## Updating the Knowledge Base

The file `src/main/resources/guardian-knowledge-base.json` is the source of truth
for all managed versions and BOM mappings. It is updated automatically by the
Guardian CI pipeline every Monday. To sync manually:

```bash
# Copy the latest knowledge base from the Guardian repo
cp ../maven-guardian/scripts/generate-kb.sh .
./generate-kb.sh > src/main/resources/guardian-knowledge-base.json
mvn package -q
```
