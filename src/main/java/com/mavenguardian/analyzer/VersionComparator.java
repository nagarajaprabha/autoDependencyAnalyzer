package com.mavenguardian.analyzer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares Maven version strings.
 *
 * Handles standard semver (1.2.3), qualifier versions (6.5.2.Final, 3.3.0-jre),
 * date versions (20240325.1), and snapshot/rc qualifiers.
 *
 * Returns negative if a < b, 0 if equal, positive if a > b.
  * @author Nagaraja
 */
public class VersionComparator {

    private static final Pattern VERSION_PART = Pattern.compile("(\\d+)");

    /**
     * Compare two version strings numerically.
     * Non-numeric qualifiers (Final, RELEASE, jre, GA) are stripped before comparison.
     *
     * @return negative if a is older, 0 if same, positive if a is newer
     */
    public static int compare(String a, String b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        if (a.equals(b)) return 0;

        int[] partsA = numericParts(a);
        int[] partsB = numericParts(b);

        int len = Math.max(partsA.length, partsB.length);
        for (int i = 0; i < len; i++) {
            int pa = i < partsA.length ? partsA[i] : 0;
            int pb = i < partsB.length ? partsB[i] : 0;
            if (pa != pb) return Integer.compare(pa, pb);
        }
        return 0;
    }

    public static boolean isOlderThan(String version, String reference) {
        return compare(version, reference) < 0;
    }

    public static boolean isSameAs(String version, String reference) {
        return compare(version, reference) == 0;
    }

    public static boolean isNewerThan(String version, String reference) {
        return compare(version, reference) > 0;
    }

    private static int[] numericParts(String version) {
        Matcher m = VERSION_PART.matcher(version);
        java.util.List<Integer> parts = new java.util.ArrayList<>();
        while (m.find()) {
            parts.add(Integer.parseInt(m.group(1)));
        }
        return parts.stream().mapToInt(Integer::intValue).toArray();
    }
}
