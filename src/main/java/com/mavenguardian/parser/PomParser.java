package com.mavenguardian.parser;

import com.mavenguardian.model.Dependency;
import com.mavenguardian.model.ParsedPom;
import com.mavenguardian.model.PreservedSections;
import org.w3c.dom.*;
import org.xml.sax.SAXException;

import javax.xml.parsers.*;
import javax.xml.transform.*;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * Parses a {@code pom.xml} into a {@link ParsedPom} using the JDK DOM parser.
 *
 * Two categories of content are extracted:
 *
 * 1. INTERPRETED — dependencies, coordinates, properties used for version
 *    resolution. The analyzer and migrator work with these as Java objects.
 *
 * 2. PRESERVED — everything that must survive migration unchanged:
 *    {@code sonar.*} exclusions, build plugins, profiles, reporting, SCM,
 *    tool properties, dependency exclusions. Captured as raw XML strings
 *    and written back verbatim by the migrator.
 *
 * Property classification rules:
 *   - Keys starting with sonar.*, checkstyle.*, pmd.*, jacoco.*, spotbugs.*,
 *     enforcer.*, surefire.*, failsafe.*, maven.*, project.*, argLine → CUSTOM (kept)
 *   - Keys ending in .version or -version that are NOT tool properties → VERSION (stripped)
 *   - Everything else (encoding, java.version, app-specific flags) → CUSTOM (kept)
  * @author Nagaraja
 */
public class PomParser {

    private static final Pattern PROPERTY_REF = Pattern.compile("\\$\\{([^}]+)}");
    private static final String  GUARDIAN_GROUP = "io.github.maven-guardian";

    private static final List<String> VERSION_SUFFIXES = List.of(
            ".version", "-version", ".Version", ".VERSION"
    );

    // Properties with these prefixes are always preserved regardless of their name
    private static final List<String> ALWAYS_PRESERVE_PREFIXES = List.of(
            "sonar.", "checkstyle.", "pmd.", "jacoco.", "spotbugs.", "findbugs.",
            "owasp.", "enforcer.", "surefire.", "failsafe.", "cobertura.", "pitest.",
            "project.", "maven.", "argLine", "jvm.", "test.", "spring."
    );

    // ── Public API ──────────────────────────────────────────────────

    public ParsedPom parse(Path pomPath) throws PomParseException {
        try (InputStream is = Files.newInputStream(pomPath)) {
            return parse(is, pomPath);
        } catch (IOException e) {
            throw new PomParseException("Cannot read file: " + pomPath, e);
        }
    }

    public ParsedPom parse(InputStream is, Path sourcePath) throws PomParseException {
        Document doc = buildDocument(is, sourcePath);
        Element root = doc.getDocumentElement();

        Map<String, String> allProps = parseAllProperties(root);

        Element parentEl = firstChild(root, "parent");
        boolean hasParent = parentEl != null;
        String  parentG   = hasParent ? text(parentEl, "groupId")    : null;
        String  parentA   = hasParent ? text(parentEl, "artifactId") : null;
        String  parentV   = hasParent ? text(parentEl, "version")    : null;

        String groupId    = coalesce(text(root, "groupId"), parentG);
        String version    = coalesce(text(root, "version"), parentV);
        String artifactId = text(root, "artifactId");
        String packaging  = coalesce(text(root, "packaging"), "jar");

        List<Dependency> deps        = parseDependencies(root, "dependencies", allProps);
        List<Dependency> managedDeps = parseDependencies(root, "dependencyManagement/dependencies", allProps);

        boolean alreadyUsesGuardian  = GUARDIAN_GROUP.equals(parentG)
                || managedDeps.stream().anyMatch(d -> GUARDIAN_GROUP.equals(d.groupId()))
                || deps.stream().anyMatch(d -> GUARDIAN_GROUP.equals(d.groupId()));

        PreservedSections preserved = extractPreservedSections(root, allProps);

        return new ParsedPom(
                sourcePath, groupId, artifactId, version, packaging,
                Collections.unmodifiableList(deps),
                Collections.unmodifiableList(managedDeps),
                Collections.unmodifiableMap(allProps),
                hasParent, parentG, parentA, parentV,
                alreadyUsesGuardian, preserved
        );
    }

    // ── Preserved section extraction ─────────────────────────────────

    private PreservedSections extractPreservedSections(Element root,
                                                        Map<String, String> allProps) {
        // Classify every property
        Map<String, String> customProps  = new LinkedHashMap<>();
        Map<String, String> versionProps = new LinkedHashMap<>();
        List<String> sonarKeys           = new ArrayList<>();
        Set<String>  toolPrefixesFound   = new LinkedHashSet<>();

        for (Map.Entry<String, String> e : allProps.entrySet()) {
            String key = e.getKey();
            String val = e.getValue();

            if (isAlwaysPreserved(key)) {
                customProps.put(key, val);
                if (key.startsWith("sonar.")) {
                    sonarKeys.add(key);
                }
                ALWAYS_PRESERVE_PREFIXES.stream()
                        .filter(key::startsWith)
                        .findFirst()
                        .ifPresent(toolPrefixesFound::add);
            } else if (isVersionProperty(key)) {
                versionProps.put(key, val);
            } else {
                // encoding, java version flags, custom app properties — keep them
                customProps.put(key, val);
            }
        }

        // Serialize major sections as raw XML
        String buildXml                  = serializeChild(root, "build");
        String reportingXml              = serializeChild(root, "reporting");
        String distributionManagementXml = serializeChild(root, "distributionManagement");
        String repositoriesXml           = serializeChild(root, "repositories");
        String pluginRepositoriesXml     = serializeChild(root, "pluginRepositories");
        String scmXml                    = serializeChild(root, "scm");
        String ciManagementXml           = serializeChild(root, "ciManagement");
        String issueManagementXml        = serializeChild(root, "issueManagement");

        // Each <profile> preserved separately
        List<String> profilesXml = new ArrayList<>();
        Element profilesEl = firstChild(root, "profiles");
        if (profilesEl != null) {
            NodeList children = profilesEl.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node n = children.item(i);
                if (n.getNodeType() == Node.ELEMENT_NODE && "profile".equals(n.getNodeName())) {
                    serializeNode(n).ifPresent(profilesXml::add);
                }
            }
        }

        // Per-dependency <exclusions> — keyed by groupId:artifactId
        Map<String, String> depExclusions = extractDependencyExclusions(root);

        return new PreservedSections(
                Collections.unmodifiableMap(customProps),
                Collections.unmodifiableMap(versionProps),
                buildXml, reportingXml,
                Collections.unmodifiableList(profilesXml),
                distributionManagementXml, repositoriesXml,
                pluginRepositoriesXml, scmXml, ciManagementXml, issueManagementXml,
                Collections.unmodifiableMap(depExclusions),
                Collections.unmodifiableList(sonarKeys),
                new ArrayList<>(toolPrefixesFound)
        );
    }

    private Map<String, String> extractDependencyExclusions(Element root) {
        Map<String, String> result = new LinkedHashMap<>();
        Element depsEl = resolveSimplePath(root, "dependencies");
        if (depsEl == null) return result;

        NodeList nodes = depsEl.getElementsByTagName("dependency");
        for (int i = 0; i < nodes.getLength(); i++) {
            Node n = nodes.item(i);
            if (!(n instanceof Element dep)) continue;
            if (!dep.getParentNode().equals(depsEl)) continue;

            String g = text(dep, "groupId");
            String a = text(dep, "artifactId");
            Element exclusionsEl = firstChild(dep, "exclusions");
            if (g != null && a != null && exclusionsEl != null) {
                serializeNode(exclusionsEl).ifPresent(xml ->
                        result.put(g + ":" + a, xml));
            }
        }
        return result;
    }

    // ── Property classification ───────────────────────────────────────

    private boolean isAlwaysPreserved(String key) {
        return ALWAYS_PRESERVE_PREFIXES.stream().anyMatch(key::startsWith);
    }

    private boolean isVersionProperty(String key) {
        if (isAlwaysPreserved(key)) return false;
        return VERSION_SUFFIXES.stream().anyMatch(key::endsWith);
    }

    // ── XML serialization ─────────────────────────────────────────────

    private String serializeChild(Element root, String childTag) {
        Element child = firstChild(root, childTag);
        return child == null ? null : serializeNode(child).orElse(null);
    }

    private Optional<String> serializeNode(Node node) {
        try {
            Transformer tf = TransformerFactory.newInstance().newTransformer();
            tf.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            tf.setOutputProperty(OutputKeys.INDENT, "yes");
            tf.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            StringWriter sw = new StringWriter();
            tf.transform(new DOMSource(node), new StreamResult(sw));
            return Optional.of(sw.toString().strip());
        } catch (TransformerException e) {
            return Optional.empty();
        }
    }

    // ── Dependency parsing ────────────────────────────────────────────

    private Map<String, String> parseAllProperties(Element root) {
        Map<String, String> props = new LinkedHashMap<>();
        Element propsEl = firstChild(root, "properties");
        if (propsEl == null) return props;
        NodeList children = propsEl.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE) {
                String val = n.getTextContent().trim();
                if (!val.isBlank()) props.put(n.getNodeName(), val);
            }
        }
        return props;
    }

    private List<Dependency> parseDependencies(Element root, String path,
                                                Map<String, String> props) {
        List<Dependency> result = new ArrayList<>();
        Element container = resolveSimplePath(root, path);
        if (container == null) return result;

        NodeList nodes = container.getElementsByTagName("dependency");
        for (int i = 0; i < nodes.getLength(); i++) {
            Node n = nodes.item(i);
            if (!(n instanceof Element dep)) continue;
            if (!dep.getParentNode().equals(container)) continue;

            String g      = text(dep, "groupId");
            String a      = text(dep, "artifactId");
            String ver    = resolveProperty(text(dep, "version"), props);
            String scope  = coalesce(text(dep, "scope"), "compile");
            boolean opt   = "true".equalsIgnoreCase(text(dep, "optional"));

            if (g != null && !g.isBlank() && a != null && !a.isBlank()) {
                result.add(new Dependency(g, a, ver, scope, opt));
            }
        }
        return result;
    }

    // ── DOM helpers ───────────────────────────────────────────────────

    private Document buildDocument(InputStream is, Path path) throws PomParseException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setNamespaceAware(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder.parse(is);
        } catch (ParserConfigurationException e) {
            throw new PomParseException("XML parser configuration error", e);
        } catch (SAXException e) {
            throw new PomParseException("Invalid XML in " + path + ": " + e.getMessage(), e);
        } catch (IOException e) {
            throw new PomParseException("IO error reading " + path, e);
        }
    }

    private Element resolveSimplePath(Element from, String path) {
        Element current = from;
        for (String part : path.split("/")) {
            current = firstChild(current, part);
            if (current == null) return null;
        }
        return current;
    }

    private Element firstChild(Element parent, String tag) {
        NodeList list = parent.getChildNodes();
        for (int i = 0; i < list.getLength(); i++) {
            Node n = list.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE && tag.equals(n.getNodeName())) {
                return (Element) n;
            }
        }
        return null;
    }

    private String text(Element parent, String tag) {
        Element child = firstChild(parent, tag);
        if (child == null) return null;
        String t = child.getTextContent().trim();
        return t.isBlank() ? null : t;
    }

    private String resolveProperty(String value, Map<String, String> props) {
        if (value == null) return null;
        Matcher m = PROPERTY_REF.matcher(value);
        if (!m.matches()) return value;
        return props.getOrDefault(m.group(1), value);
    }

    private String coalesce(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v;
        return null;
    }

    public static class PomParseException extends Exception {
        public PomParseException(String message, Throwable cause) { super(message, cause); }
        public PomParseException(String message)                  { super(message); }
    }
}
