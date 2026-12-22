package com.openwebstart.jvm;

import com.openwebstart.jvm.localfinder.JdkFinder;
import com.openwebstart.jvm.localfinder.SystemRuntimeFinder;
import com.openwebstart.jvm.os.OperationSystem;
import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import net.adoptopenjdk.icedteaweb.Assert;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.adoptopenjdk.icedteaweb.logging.Logger;
import net.adoptopenjdk.icedteaweb.logging.LoggerFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static com.openwebstart.config.OwsDefaultsProvider.SEARCH_JVM_ON_PATH_AND_JAVA_HOME;
import static com.openwebstart.jvm.util.JavaHomeUtils.isSameJvm;

/**
 * Used if no suitable runtime known to OWS was found for a requested JRE: checks whether one of the JVMs found on the
 * {@code PATH} or the one referenced by the {@code JAVA_HOME} environment variable (in this order) matches the requested version, vendor and operating system (including the supported version range).
 * <p>
 * Only done if enabled by {@code ows.jvm.manager.searchOnPathAndJavaHome=true}.
 * The {@code PATH} comes first since its first JVM is the one used when running {@code java} on the command line.
 * The JVMs on the {@code PATH} are checked in the order of the {@code PATH}, the first matching one is used.
 * The {@code JAVA_HOME} is only looked at if no JVM on the {@code PATH} matches.
 * The runtime is not added to the runtimes managed by OWS.
 * A JVM which is already known by OWS is ignored since it has already been considered (or was deactivated by the user).
 */
class SystemJavaRuntimeFallback {

    private static final Logger LOG = LoggerFactory.getLogger(SystemJavaRuntimeFallback.class);

    private final BooleanSupplier enabled;
    private final Supplier<SystemRuntimeFinder> finder;
    private final Function<Path, LocalJavaRuntime> runtimeDetector;
    private final Predicate<Path> knownJavaHome;

    SystemJavaRuntimeFallback() {
        this(RuntimeManagerConfig::isSearchOnPathAndJavaHome,
                SystemRuntimeFinder::fromSystem,
                JdkFinder::getLocalJavaRuntime,
                LocalRuntimeManager.getInstance()::isKnownJavaHome);
    }

    SystemJavaRuntimeFallback(final BooleanSupplier enabled, final Supplier<SystemRuntimeFinder> finder,
                              final Function<Path, LocalJavaRuntime> runtimeDetector, final Predicate<Path> knownJavaHome) {
        this.enabled = Assert.requireNonNull(enabled, "enabled");
        this.finder = Assert.requireNonNull(finder, "finder");
        this.runtimeDetector = Assert.requireNonNull(runtimeDetector, "runtimeDetector");
        this.knownJavaHome = Assert.requireNonNull(knownJavaHome, "knownJavaHome");
    }

    /**
     * @return a JVM from {@code PATH} or {@code JAVA_HOME} matching the requirements if enabled, otherwise empty
     */
    Optional<LocalJavaRuntime> find(final VersionString versionString, final Vendor vendor, final OperationSystem os) {
        Assert.requireNonNull(versionString, "versionString");
        Assert.requireNonNull(vendor, "vendor");
        Assert.requireNonNull(os, "os");

        if (!enabled.getAsBoolean()) {
            LOG.debug("Not looking for a system JVM since '{}' is not set to true", SEARCH_JVM_ON_PATH_AND_JAVA_HOME);
            return Optional.empty();
        }

        LOG.info("Looking for a system JVM matching version '{}', vendor '{}' and os '{}'",
                versionString, vendor, os);

        final SystemRuntimeFinder systemFinder = finder.get();

        final List<Path> fromPath = systemFinder.findOnPath();

        final Optional<LocalJavaRuntime> pathRuntime = fromPath.stream()
                .map(javaHome -> check(javaHome, versionString, vendor, os))
                .filter(Optional::isPresent)
                .map(Optional::get)
                .findFirst();
        if (pathRuntime.isPresent()) {
            return pathRuntime;
        }

        final Optional<Path> fromJavaHome = systemFinder.findInJavaHome();
        if (fromJavaHome.isPresent() && fromPath.stream().anyMatch(javaHome -> isSameJvm(javaHome, fromJavaHome.get()))) {
            LOG.debug("JVM '{}' has already been checked", fromJavaHome.get());
        } else {
            final Optional<LocalJavaRuntime> javaHomeRuntime = fromJavaHome
                    .flatMap(javaHome -> check(javaHome, versionString, vendor, os));
            if (javaHomeRuntime.isPresent()) {
                return javaHomeRuntime;
            }
        }

        LOG.info("No system JVM matching version '{}', vendor '{}' and os '{}' found", versionString, vendor, os);
        return Optional.empty();
    }

    private Optional<LocalJavaRuntime> check(final Path javaHome, final VersionString versionString,
                                             final Vendor vendor, final OperationSystem os) {
        if (knownJavaHome.test(javaHome)) {
            LOG.info("JVM '{}' is already known to OWS and has been considered before (or was deactivated), will not use it", javaHome);
            return Optional.empty();
        }

        try {
            final LocalJavaRuntime runtime = runtimeDetector.apply(javaHome);
            if (LocalRuntimeManager.matches(runtime, versionString, vendor, os)) {
                LOG.info("JVM '{}' ({}) matches requested version '{}', vendor '{}' and os '{}'",
                        javaHome, runtime, versionString, vendor, os);
                return Optional.of(runtime);
            }
            logNotMatched(javaHome, runtime, versionString, vendor, os);
        } catch (final Exception e) {
            LOG.warn("Cannot use JVM '{}': {}", javaHome, e.getMessage());
        }
        return Optional.empty();
    }

    private static void logNotMatched(final Path javaHome, final LocalJavaRuntime runtime, final VersionString versionString,
                                      final Vendor vendor, final OperationSystem os) {
        final String supportedRange = Optional.ofNullable(RuntimeManagerConfig.getSupportedVersionRange())
                .map(range -> " or is outside the supported version range '" + range + "'")
                .orElse("");
        LOG.info("JVM '{}' ({}) does not match requested version '{}', vendor '{}' and os '{}'{}",
                javaHome, runtime, versionString, vendor, os, supportedRange);
    }
}
