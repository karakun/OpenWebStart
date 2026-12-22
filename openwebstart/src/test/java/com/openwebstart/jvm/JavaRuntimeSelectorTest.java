package com.openwebstart.jvm;

import com.openwebstart.jvm.localfinder.SystemRuntimeFinder;
import com.openwebstart.jvm.os.OperationSystem;
import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.sourceforge.jnlp.config.DeploymentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static com.openwebstart.jvm.RuntimeUpdateStrategy.NO_REMOTE;
import static com.openwebstart.jvm.runtimes.Vendor.ANY_VENDOR;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaRuntimeSelectorTest {

    // no runtime known to OWS has this version
    private static final VersionString UNKNOWN_VERSION = VersionString.fromString("99*");

    private static final Path SYSTEM_JVM = Paths.get("jdks", "jdk-99").toAbsolutePath();

    private static final String SYSTEM_JVM_VENDOR = "Eclipse Adoptium";

    private final SystemJavaRuntimeMatcher defaultMatcher = matcher(OperationSystem.getLocalSystem());

    @BeforeEach
    void init() {
        RuntimeManagerConfig.setConfiguration(new DeploymentConfiguration());
        RuntimeManagerConfig.setStrategy(NO_REMOTE);
        // avoids the vendor migration which saves the configuration
        RuntimeManagerConfig.setDefaultVendor(ANY_VENDOR.toString());
    }

    @AfterEach
    void reset() {
        RuntimeManagerConfig.setConfiguration(null);
    }

    @Test
    void regularLookupDoesNotUseSystemJvm() {
        //given
        final AtomicInteger systemLookups = new AtomicInteger();
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, finder(systemLookups), defaultMatcher);

        //when
        final Optional<LocalJavaRuntime> runtime = selector.getJavaRuntime(UNKNOWN_VERSION, ANY_VENDOR, null, false);

        //than
        assertFalse(runtime.isPresent());
        assertEquals(0, systemLookups.get());
    }

    @Test
    void systemJvmIsFound() {
        //given
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, finder(new AtomicInteger()), defaultMatcher);

        //when
        final Optional<LocalJavaRuntime> runtime = selector.getSystemJavaRuntime(UNKNOWN_VERSION, ANY_VENDOR, false);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(SYSTEM_JVM, runtime.get().getJavaHome());
    }

    @Test
    void systemJvmMustMatchVendorFromJnlp() {
        //given
        RuntimeManagerConfig.setVendorFromJnlpAllowed(true);
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, finder(new AtomicInteger()), defaultMatcher);

        //when
        final Optional<LocalJavaRuntime> otherVendor = selector.getSystemJavaRuntime(UNKNOWN_VERSION, Vendor.fromString("Karakun"), false);
        final Optional<LocalJavaRuntime> sameVendor = selector.getSystemJavaRuntime(UNKNOWN_VERSION, Vendor.fromString(SYSTEM_JVM_VENDOR), false);

        //than
        assertFalse(otherVendor.isPresent());
        assertTrue(sameVendor.isPresent());
    }

    @Test
    void systemJvmMustMatchArchitecture() {
        //given
        final OperationSystem localOs = OperationSystem.getLocalSystem();
        final OperationSystem localOs32bit = localOs.getVariant32bit();
        final JavaRuntimeSelector selectorWithLocalJvm = new JavaRuntimeSelector(null, null, finder(new AtomicInteger()), matcher(localOs));
        final JavaRuntimeSelector selectorWith32bitJvm = new JavaRuntimeSelector(null, null, finder(new AtomicInteger()), matcher(localOs32bit));

        //when
        final Optional<LocalJavaRuntime> localJvm = selectorWithLocalJvm.getSystemJavaRuntime(UNKNOWN_VERSION, ANY_VENDOR, true);
        final Optional<LocalJavaRuntime> jvm32bit = selectorWith32bitJvm.getSystemJavaRuntime(UNKNOWN_VERSION, ANY_VENDOR, true);

        //than
        assertTrue(jvm32bit.isPresent());
        // an OS without a 32 bit variant (e.g. macOS) is its own 32 bit variant, so its JVMs match a 32 bit request
        assertEquals(localOs32bit == localOs, localJvm.isPresent());
    }

    /**
     * @return a matcher detecting every candidate as a JVM for the given OS
     */
    private static SystemJavaRuntimeMatcher matcher(final OperationSystem os) {
        return new SystemJavaRuntimeMatcher(
                p -> LocalJavaRuntime.createPreInstalled("99.0.1", os, SYSTEM_JVM_VENDOR, p),
                p -> false);
    }

    private static SystemRuntimeFinder finder(final AtomicInteger lookups) {
        return new SystemRuntimeFinder(Collections.emptyMap(), null) {
            @Override
            public List<Path> findAll() {
                lookups.incrementAndGet();
                return Collections.singletonList(SYSTEM_JVM);
            }
        };
    }
}
