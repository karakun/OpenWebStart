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
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static com.openwebstart.jvm.util.JavaHomeUtils.isSameJvm;

/**
 * Finds a JVM on the {@code PATH} or referenced by the {@code JAVA_HOME} environment variable which matches a requested
 * version, vendor and operating system, including the supported version range from the configuration.
 * <p>
 * The JVMs on the {@code PATH} are checked first, in the order of the {@code PATH}, so the JVM used when running
 * {@code java} on the command line comes first. The JVM in {@code JAVA_HOME} is only checked if none of them matches.
 * The first matching JVM is returned.
 * <p>
 * JVMs already known to OWS (active or deactivated) are skipped. The returned runtime is not added to the runtimes
 * managed by OWS.
 */
class SystemJavaRuntimeFallback {

    private static final Logger LOG = LoggerFactory.getLogger(SystemJavaRuntimeFallback.class);

    private final Supplier<SystemRuntimeFinder> finder;
    private final Function<Path, LocalJavaRuntime> runtimeDetector;
    private final Predicate<Path> knownJavaHome;

    SystemJavaRuntimeFallback() {
        this(SystemRuntimeFinder::fromSystem,
                JdkFinder::getLocalJavaRuntime,
                LocalRuntimeManager.getInstance()::isKnownJavaHome);
    }

    SystemJavaRuntimeFallback(final Supplier<SystemRuntimeFinder> finder, final Function<Path, LocalJavaRuntime> runtimeDetector, final Predicate<Path> knownJavaHome) {
        this.finder = Assert.requireNonNull(finder, "finder");
        this.runtimeDetector = Assert.requireNonNull(runtimeDetector, "runtimeDetector");
        this.knownJavaHome = Assert.requireNonNull(knownJavaHome, "knownJavaHome");
    }

    /**
     * @return a JVM from {@code PATH} or {@code JAVA_HOME} matching the requirements, otherwise empty
     */
    Optional<LocalJavaRuntime> find(final VersionString versionString, final Vendor vendor, final OperationSystem os) {
        Assert.requireNonNull(versionString, "versionString");
        Assert.requireNonNull(vendor, "vendor");
        Assert.requireNonNull(os, "os");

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
