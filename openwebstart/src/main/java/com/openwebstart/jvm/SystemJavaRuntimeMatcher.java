package com.openwebstart.jvm;

import com.openwebstart.jvm.localfinder.JdkFinder;
import com.openwebstart.jvm.os.OperationSystem;
import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import net.adoptopenjdk.icedteaweb.Assert;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.adoptopenjdk.icedteaweb.logging.Logger;
import net.adoptopenjdk.icedteaweb.logging.LoggerFactory;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Selects the first of the given JVM installations (e.g. those on the {@code PATH} or in {@code JAVA_HOME}) which
 * matches a requested version, vendor and operating system, including the supported version range from the configuration.
 * <p>
 * The candidates are checked in the given order, stopping at the first match. Each checked candidate is started to
 * determine its version, vendor and operating system. The result of this detection (including a failure) is cached
 * for the lifetime of the instance, so a JVM is started at most once even if it is checked for several requests.
 * An instance is meant to be used for a single launch and is not thread safe.
 * <p>
 * JVMs already known to OWS (active or deactivated) are skipped. The returned runtime is not added to the runtimes
 * managed by OWS.
 */
class SystemJavaRuntimeMatcher {

    private static final Logger LOG = LoggerFactory.getLogger(SystemJavaRuntimeMatcher.class);

    private final Function<Path, LocalJavaRuntime> runtimeDetector;
    private final Predicate<Path> knownJavaHome;

    // detected runtime per java home, empty if the detection failed
    private final Map<Path, Optional<LocalJavaRuntime>> detectedRuntimes = new HashMap<>();

    SystemJavaRuntimeMatcher() {
        this(JdkFinder::getLocalJavaRuntime, LocalRuntimeManager.getInstance()::isKnownJavaHome);
    }

    /**
     * @param runtimeDetector determines the runtime of a java home (by starting it)
     * @param knownJavaHome   tells whether a java home belongs to a runtime known to OWS
     */
    SystemJavaRuntimeMatcher(final Function<Path, LocalJavaRuntime> runtimeDetector, final Predicate<Path> knownJavaHome) {
        this.runtimeDetector = Assert.requireNonNull(runtimeDetector, "runtimeDetector");
        this.knownJavaHome = Assert.requireNonNull(knownJavaHome, "knownJavaHome");
    }

    /**
     * @param candidates the java homes to check, in order of preference
     * @return the first candidate matching the requirements, otherwise empty
     */
    Optional<LocalJavaRuntime> find(final List<Path> candidates, final VersionString versionString, final Vendor vendor, final OperationSystem os) {
        Assert.requireNonNull(candidates, "candidates");
        Assert.requireNonNull(versionString, "versionString");
        Assert.requireNonNull(vendor, "vendor");
        Assert.requireNonNull(os, "os");

        LOG.info("Looking for a system JVM matching version '{}', vendor '{}' and os '{}'",
                versionString, vendor, os);

        // the candidates are checked lazily: no JVM is started after the first match
        final Optional<LocalJavaRuntime> runtime = candidates.stream()
                .map(javaHome -> check(javaHome, versionString, vendor, os))
                .filter(Optional::isPresent)
                .map(Optional::get)
                .findFirst();

        if (!runtime.isPresent()) {
            LOG.info("No system JVM matching version '{}', vendor '{}' and os '{}' found", versionString, vendor, os);
        }
        return runtime;
    }

    private Optional<LocalJavaRuntime> check(final Path javaHome, final VersionString versionString,
                                             final Vendor vendor, final OperationSystem os) {
        if (knownJavaHome.test(javaHome)) {
            LOG.info("JVM '{}' is already known to OWS and has been considered before (or was deactivated), will not use it", javaHome);
            return Optional.empty();
        }

        final Optional<LocalJavaRuntime> runtimeCandidate = detect(javaHome);
        if (runtimeCandidate.isPresent()) {
            final LocalJavaRuntime runtime = runtimeCandidate.get();
            if (LocalRuntimeManager.matches(runtime, versionString, vendor, os)) {
                LOG.info("JVM '{}' ({}) matches requested version '{}', vendor '{}' and os '{}'",
                        javaHome, runtime, versionString, vendor, os);
                return runtimeCandidate;
            }
            logNotMatched(javaHome, runtime, versionString, vendor, os);
        }
        return Optional.empty();
    }

    /**
     * @return the runtime at the given java home, empty if it cannot be determined; the JVM is only started on the
     * first call for a java home
     */
    private Optional<LocalJavaRuntime> detect(final Path javaHome) {
        return detectedRuntimes.computeIfAbsent(javaHome, home -> {
            try {
                return Optional.of(runtimeDetector.apply(home));
            } catch (final Exception e) {
                LOG.warn("Cannot use JVM '{}': {}", home, e.getMessage());
                return Optional.empty();
            }
        });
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
