package com.mavenguardian;

import com.mavenguardian.analyzer.VersionComparator;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

/**
 * @author Nagaraja
 */
class VersionComparatorTest {

    @Test void equalVersions()         { assertThat(VersionComparator.compare("2.17.1", "2.17.1")).isEqualTo(0); }
    @Test void olderPatch()            { assertThat(VersionComparator.compare("2.17.0", "2.17.1")).isNegative(); }
    @Test void newerPatch()            { assertThat(VersionComparator.compare("2.17.2", "2.17.1")).isPositive(); }
    @Test void olderMinor()            { assertThat(VersionComparator.compare("2.16.0", "2.17.1")).isNegative(); }
    @Test void olderMajor()            { assertThat(VersionComparator.compare("1.99.9", "2.0.0")).isNegative(); }
    @Test void qualifiedVersion()      { assertThat(VersionComparator.compare("6.5.1.Final", "6.5.2.Final")).isNegative(); }
    @Test void jreSuffix()             { assertThat(VersionComparator.compare("33.1.0-jre", "33.2.0-jre")).isNegative(); }
    @Test void dateVersion()           { assertThat(VersionComparator.compare("20230101.1", "20240325.1")).isNegative(); }
    @Test void nullAisOlder()          { assertThat(VersionComparator.compare(null, "1.0.0")).isNegative(); }
    @Test void bothNull()              { assertThat(VersionComparator.compare(null, null)).isEqualTo(0); }
    @Test void isOlderThanTrue()       { assertThat(VersionComparator.isOlderThan("5.9.0", "5.10.3")).isTrue(); }
    @Test void isOlderThanFalse()      { assertThat(VersionComparator.isOlderThan("5.10.3", "5.9.0")).isFalse(); }
    @Test void isSameAsTrue()          { assertThat(VersionComparator.isSameAs("42.7.3", "42.7.3")).isTrue(); }
}
