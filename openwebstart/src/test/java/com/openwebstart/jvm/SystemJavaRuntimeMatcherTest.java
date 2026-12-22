package com.openwebstart.jvm;

import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionId;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.sourceforge.jnlp.config.DeploymentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.openwebstart.jvm.os.OperationSystem.WIN64;
import static com.openwebstart.jvm.runtimes.Vendor.ANY_VENDOR;
import static com.openwebstart.jvm.runtimes.Vendor.ORACLE;
import static java.util.Arrays.asList;
import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SystemJavaRuntimeMatcherTest {

    private static final Path JDK_11 = Paths.get("jdks", "jdk-11").toAbsolutePath();
    private static final Path JDK_17 = Paths.get("jdks", "jdk-17").toAbsolutePath();

    private static final Function<Path, LocalJavaRuntime> DETECTOR = p -> LocalJavaRuntime.createPreInstalled(
            p.getFileName().toString().equals("jdk-17") ? "17.0.2" : "11.0.1", WIN64, "Eclipse Adoptium", p);

    private final SystemJavaRuntimeMatcher defaultMatcher = new SystemJavaRuntimeMatcher(DETECTOR, p -> false);

    @BeforeEach
    void init() {
        RuntimeManagerConfig.setConfiguration(new DeploymentConfiguration());
    }

    @AfterEach
    void reset() {
        RuntimeManagerConfig.setConfiguration(null);
    }

    @Test
    void matchingRuntimeIsFound() {
        //when
        final Optional<LocalJavaRuntime> runtime = defaultMatcher.find(singletonList(JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VersionId.fromString("11.0.1"), runtime.get().getVersion());
        assertEquals(JDK_11, runtime.get().getJavaHome());
        assertFalse(runtime.get().isManaged());
    }

    @Test
    void versionDoesNotMatch() {
        assertFalse(defaultMatcher.find(singletonList(JDK_11), VersionString.fromString("1.8*"), ANY_VENDOR, WIN64).isPresent());
    }

    @Test
    void vendorDoesNotMatch() {
        assertFalse(defaultMatcher.find(singletonList(JDK_11), VersionString.fromString("11+"), ORACLE, WIN64).isPresent());
    }

    @Test
    void osDoesNotMatch() {
        assertFalse(defaultMatcher.find(singletonList(JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64.getVariant32bit()).isPresent());
    }

    @Test
    void outsideSupportedVersionRange() {
        //given
        RuntimeManagerConfig.setSupportedVersionRange(VersionString.fromString("17+"));

        //than
        assertFalse(defaultMatcher.find(singletonList(JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64).isPresent());
    }

    @Test
    void detectionFails() {
        //given
        final SystemJavaRuntimeMatcher matcher = new SystemJavaRuntimeMatcher(
                p -> {
                    throw new IllegalStateException("cannot read properties");
                }, p -> false);

        //than
        assertFalse(matcher.find(singletonList(JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64).isPresent());
    }

    @Test
    void firstMatchingCandidateIsUsed() {
        //when
        final Optional<LocalJavaRuntime> runtime = defaultMatcher.find(asList(JDK_17, JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(JDK_17, runtime.get().getJavaHome());
    }

    @Test
    void laterCandidateIsUsedIfFirstDoesNotMatch() {
        //when
        final Optional<LocalJavaRuntime> runtime = defaultMatcher.find(asList(JDK_17, JDK_11), VersionString.fromString("11*"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(JDK_11, runtime.get().getJavaHome());
    }

    @Test
    void candidatesAreOnlyCheckedUntilTheFirstMatch() {
        //given
        final AtomicInteger detectorCalls = new AtomicInteger();
        final SystemJavaRuntimeMatcher matcher = new SystemJavaRuntimeMatcher(
                p -> {
                    detectorCalls.incrementAndGet();
                    return DETECTOR.apply(p);
                }, p -> false);

        //when
        final Optional<LocalJavaRuntime> runtime = matcher.find(asList(JDK_11, JDK_17), VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(JDK_11, runtime.get().getJavaHome());
        assertEquals(1, detectorCalls.get());
    }

    @Test
    void allCandidatesAreCheckedIfNoneMatches() {
        //given
        final AtomicInteger detectorCalls = new AtomicInteger();
        final SystemJavaRuntimeMatcher matcher = new SystemJavaRuntimeMatcher(
                p -> {
                    detectorCalls.incrementAndGet();
                    return DETECTOR.apply(p);
                }, p -> false);

        //when
        final Optional<LocalJavaRuntime> runtime = matcher.find(asList(JDK_17, JDK_11), VersionString.fromString("1.8*"), ANY_VENDOR, WIN64);

        //than
        assertFalse(runtime.isPresent());
        assertEquals(2, detectorCalls.get());
    }

    @Test
    void alreadyKnownRuntimeIsIgnored() {
        //given
        final AtomicBoolean detectorCalled = new AtomicBoolean(false);
        final SystemJavaRuntimeMatcher matcher = new SystemJavaRuntimeMatcher(
                p -> {
                    detectorCalled.set(true);
                    return DETECTOR.apply(p);
                }, p -> true);

        //when
        final Optional<LocalJavaRuntime> runtime = matcher.find(asList(JDK_17, JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertFalse(runtime.isPresent());
        assertFalse(detectorCalled.get());
    }

    @Test
    void noCandidates() {
        assertFalse(defaultMatcher.find(emptyList(), VersionString.fromString("11+"), ANY_VENDOR, WIN64).isPresent());
    }

    @Test
    void eachJvmIsDetectedOnlyOnceForSeveralRequests() {
        //given
        final Map<Path, Integer> detectorCalls = new HashMap<>();
        final SystemJavaRuntimeMatcher matcher = new SystemJavaRuntimeMatcher(
                p -> {
                    detectorCalls.merge(p, 1, Integer::sum);
                    return DETECTOR.apply(p);
                }, p -> false);

        //when
        // like a JNLP file requesting 1.8*, 17+ and 11* (in this order)
        final Optional<LocalJavaRuntime> first = matcher.find(asList(JDK_11, JDK_17), VersionString.fromString("1.8*"), ANY_VENDOR, WIN64);
        final Optional<LocalJavaRuntime> second = matcher.find(asList(JDK_11, JDK_17), VersionString.fromString("17+"), ANY_VENDOR, WIN64);
        final Optional<LocalJavaRuntime> third = matcher.find(asList(JDK_11, JDK_17), VersionString.fromString("11*"), ANY_VENDOR, WIN64);

        //than
        // the cached runtimes are still matched against each request
        assertFalse(first.isPresent());
        assertEquals(JDK_17, second.map(LocalJavaRuntime::getJavaHome).orElse(null));
        assertEquals(JDK_11, third.map(LocalJavaRuntime::getJavaHome).orElse(null));
        assertEquals(Integer.valueOf(1), detectorCalls.get(JDK_11));
        assertEquals(Integer.valueOf(1), detectorCalls.get(JDK_17));
    }

    @Test
    void failedDetectionIsNotRetried() {
        //given
        final AtomicInteger detectorCalls = new AtomicInteger();
        final SystemJavaRuntimeMatcher matcher = new SystemJavaRuntimeMatcher(
                p -> {
                    detectorCalls.incrementAndGet();
                    throw new IllegalStateException("cannot read properties");
                }, p -> false);

        //when
        final Optional<LocalJavaRuntime> first = matcher.find(singletonList(JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64);
        final Optional<LocalJavaRuntime> second = matcher.find(singletonList(JDK_11), VersionString.fromString("1.8+"), ANY_VENDOR, WIN64);

        //than
        assertFalse(first.isPresent());
        assertFalse(second.isPresent());
        assertEquals(1, detectorCalls.get());
    }

    @Test
    void cacheIsPerInstance() {
        //given
        final AtomicInteger detectorCalls = new AtomicInteger();
        final Function<Path, LocalJavaRuntime> countingDetector = p -> {
            detectorCalls.incrementAndGet();
            return DETECTOR.apply(p);
        };

        //when
        new SystemJavaRuntimeMatcher(countingDetector, p -> false).find(singletonList(JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64);
        new SystemJavaRuntimeMatcher(countingDetector, p -> false).find(singletonList(JDK_11), VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertEquals(2, detectorCalls.get());
    }
}
