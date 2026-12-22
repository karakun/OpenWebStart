package com.openwebstart.jvm;

import com.openwebstart.config.OwsDefaultsProvider;
import com.openwebstart.jvm.localfinder.SystemRuntimeFinder;
import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionId;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.sourceforge.jnlp.config.DeploymentConfiguration;
import net.sourceforge.jnlp.config.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.openwebstart.config.OwsDefaultsProvider.SEARCH_JVM_ON_PATH_AND_JAVA_HOME;
import static com.openwebstart.jvm.os.OperationSystem.WIN64;
import static com.openwebstart.jvm.runtimes.Vendor.ANY_VENDOR;
import static com.openwebstart.jvm.runtimes.Vendor.ORACLE;
import static java.util.Arrays.asList;
import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class SystemJavaRuntimeFallbackTest {

    private static final Path JDK_11 = Paths.get("jdks", "jdk-11").toAbsolutePath();
    private static final Path JDK_17 = Paths.get("jdks", "jdk-17").toAbsolutePath();

    private static final Function<Path, LocalJavaRuntime> DETECTOR = p -> LocalJavaRuntime.createPreInstalled(
            p.getFileName().toString().equals("jdk-17") ? "17.0.2" : "11.0.1", WIN64, "Eclipse Adoptium", p);

    @BeforeEach
    void init() {
        RuntimeManagerConfig.setConfiguration(new DeploymentConfiguration());
    }

    @AfterEach
    void reset() {
        RuntimeManagerConfig.setConfiguration(null);
    }

    @Test
    void searchOnPathAndJavaHomeIsDisabledByDefault() {
        //when
        final Setting setting = new OwsDefaultsProvider().getDefaults().stream()
                .filter(s -> SEARCH_JVM_ON_PATH_AND_JAVA_HOME.equals(s.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(SEARCH_JVM_ON_PATH_AND_JAVA_HOME + " has no default"));

        //than
        assertEquals("ows.jvm.manager.searchOnPathAndJavaHome", setting.getName());
        assertEquals("false", setting.getDefaultValue());
        assertDoesNotThrow(() -> setting.getValidator().validate("true"));
        assertThrows(IllegalArgumentException.class, () -> setting.getValidator().validate("yes"));
    }

    @Test
    void searchOnPathAndJavaHomeCanBeEnabled() {
        //given
        assertFalse(RuntimeManagerConfig.isSearchOnPathAndJavaHome());

        //when
        RuntimeManagerConfig.setSearchOnPathAndJavaHome(true);

        //than
        assertTrue(RuntimeManagerConfig.isSearchOnPathAndJavaHome());
    }

    @Test
    void disabled_nothingIsSearched() {
        //given
        RuntimeManagerConfig.setSearchOnPathAndJavaHome(false);
        final SystemJavaRuntimeFallback fallback = new SystemJavaRuntimeFallback(
                RuntimeManagerConfig::isSearchOnPathAndJavaHome,
                () -> fail("PATH and JAVA_HOME must not be searched if disabled"),
                DETECTOR, p -> false);

        //when
        final Optional<LocalJavaRuntime> runtime = fallback.find(VersionString.fromString("1.8+"), ANY_VENDOR, WIN64);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    void enabled_matchingRuntimeIsFound() {
        //given
        RuntimeManagerConfig.setSearchOnPathAndJavaHome(true);
        final SystemJavaRuntimeFallback fallback = new SystemJavaRuntimeFallback(
                RuntimeManagerConfig::isSearchOnPathAndJavaHome, () -> finder(emptyList(), JDK_11), DETECTOR, p -> false);

        //when
        final Optional<LocalJavaRuntime> runtime = fallback.find(VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VersionId.fromString("11.0.1"), runtime.get().getVersion());
        assertEquals(JDK_11, runtime.get().getJavaHome());
        assertFalse(runtime.get().isManaged());
    }

    @Test
    void versionDoesNotMatch() {
        assertFalse(fallback(emptyList(), JDK_11).find(VersionString.fromString("1.8*"), ANY_VENDOR, WIN64).isPresent());
    }

    @Test
    void vendorDoesNotMatch() {
        assertFalse(fallback(emptyList(), JDK_11).find(VersionString.fromString("11+"), ORACLE, WIN64).isPresent());
    }

    @Test
    void osDoesNotMatch() {
        assertFalse(fallback(emptyList(), JDK_11).find(VersionString.fromString("11+"), ANY_VENDOR, WIN64.getVariant32bit()).isPresent());
    }

    @Test
    void outsideSupportedVersionRange() {
        //given
        RuntimeManagerConfig.setSupportedVersionRange(VersionString.fromString("17+"));

        //than
        assertFalse(fallback(emptyList(), JDK_11).find(VersionString.fromString("11+"), ANY_VENDOR, WIN64).isPresent());
    }

    @Test
    void detectionFails() {
        //given
        final SystemJavaRuntimeFallback fallback = new SystemJavaRuntimeFallback(() -> true, () -> finder(emptyList(), JDK_11),
                p -> {
                    throw new IllegalStateException("cannot read properties");
                }, p -> false);

        //than
        assertFalse(fallback.find(VersionString.fromString("11+"), ANY_VENDOR, WIN64).isPresent());
    }

    @Test
    void pathIsPreferredOverJavaHome() {
        //when
        final Optional<LocalJavaRuntime> runtime = fallback(singletonList(JDK_17), JDK_11).find(VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(JDK_17, runtime.get().getJavaHome());
    }

    @Test
    void javaHomeIsUsedIfPathDoesNotMatch() {
        //when
        final Optional<LocalJavaRuntime> runtime = fallback(singletonList(JDK_17), JDK_11).find(VersionString.fromString("11*"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(JDK_11, runtime.get().getJavaHome());
    }

    @Test
    void javaHomeIsNotLookedAtIfPathMatches() {
        //given
        final AtomicBoolean javaHomeSearched = new AtomicBoolean(false);
        final SystemRuntimeFinder finder = new SystemRuntimeFinder(Collections.emptyMap(), null) {
            @Override
            public List<Path> findOnPath() {
                return singletonList(JDK_17);
            }

            @Override
            public Optional<Path> findInJavaHome() {
                javaHomeSearched.set(true);
                return Optional.of(JDK_11);
            }
        };
        final SystemJavaRuntimeFallback fallback = new SystemJavaRuntimeFallback(() -> true, () -> finder, DETECTOR, p -> false);

        //when
        final Optional<LocalJavaRuntime> runtime = fallback.find(VersionString.fromString("17+"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertFalse(javaHomeSearched.get());
    }

    @Test
    void laterJvmOnPathIsUsedIfFirstDoesNotMatch() {
        //when
        final Optional<LocalJavaRuntime> runtime = fallback(asList(JDK_17, JDK_11), null)
                .find(VersionString.fromString("11*"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(JDK_11, runtime.get().getJavaHome());
    }

    @Test
    void jvmsOnPathAreOnlyCheckedUntilTheFirstMatch() {
        //given
        final AtomicInteger detectorCalls = new AtomicInteger();
        final SystemJavaRuntimeFallback fallback = new SystemJavaRuntimeFallback(() -> true, () -> finder(asList(JDK_11, JDK_17), null),
                p -> {
                    detectorCalls.incrementAndGet();
                    return DETECTOR.apply(p);
                }, p -> false);

        //when
        final Optional<LocalJavaRuntime> runtime = fallback.find(VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(JDK_11, runtime.get().getJavaHome());
        assertEquals(1, detectorCalls.get());
    }

    @Test
    void javaHomeSameAsLaterJvmOnPathIsNotCheckedAgain() {
        //given
        final AtomicInteger detectorCalls = new AtomicInteger();
        final SystemJavaRuntimeFallback fallback = new SystemJavaRuntimeFallback(() -> true, () -> finder(asList(JDK_17, JDK_11), JDK_11),
                p -> {
                    detectorCalls.incrementAndGet();
                    return DETECTOR.apply(p);
                }, p -> false);

        //when
        final Optional<LocalJavaRuntime> runtime = fallback.find(VersionString.fromString("1.8*"), ANY_VENDOR, WIN64);

        //than
        assertFalse(runtime.isPresent());
        assertEquals(2, detectorCalls.get());
    }

    @Test
    void sameJvmInPathAndJavaHomeIsCheckedOnce() {
        //given
        final AtomicInteger detectorCalls = new AtomicInteger();
        final SystemJavaRuntimeFallback fallback = new SystemJavaRuntimeFallback(() -> true, () -> finder(singletonList(JDK_11), JDK_11),
                p -> {
                    detectorCalls.incrementAndGet();
                    return DETECTOR.apply(p);
                }, p -> false);

        //when
        final Optional<LocalJavaRuntime> runtime = fallback.find(VersionString.fromString("1.8*"), ANY_VENDOR, WIN64);

        //than
        assertFalse(runtime.isPresent());
        assertEquals(1, detectorCalls.get());
    }

    @Test
    void alreadyKnownRuntimeIsIgnored() {
        //given
        final AtomicBoolean detectorCalled = new AtomicBoolean(false);
        final SystemJavaRuntimeFallback fallback = new SystemJavaRuntimeFallback(() -> true, () -> finder(singletonList(JDK_17), JDK_11),
                p -> {
                    detectorCalled.set(true);
                    return DETECTOR.apply(p);
                }, p -> true);

        //when
        final Optional<LocalJavaRuntime> runtime = fallback.find(VersionString.fromString("11+"), ANY_VENDOR, WIN64);

        //than
        assertFalse(runtime.isPresent());
        assertFalse(detectorCalled.get());
    }

    @Test
    void nothingFound() {
        assertFalse(fallback(emptyList(), null).find(VersionString.fromString("11+"), ANY_VENDOR, WIN64).isPresent());
    }

    private static SystemJavaRuntimeFallback fallback(final List<Path> onPath, final Path inJavaHome) {
        return new SystemJavaRuntimeFallback(() -> true, () -> finder(onPath, inJavaHome), DETECTOR, p -> false);
    }

    private static SystemRuntimeFinder finder(final List<Path> onPath, final Path inJavaHome) {
        return new SystemRuntimeFinder(Collections.emptyMap(), null) {
            @Override
            public List<Path> findOnPath() {
                return onPath;
            }

            @Override
            public Optional<Path> findInJavaHome() {
                return Optional.ofNullable(inJavaHome);
            }
        };
    }
}
