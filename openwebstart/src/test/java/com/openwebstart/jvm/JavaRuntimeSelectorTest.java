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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class JavaRuntimeSelectorTest {

    // no runtime known to OWS has this version
    private static final VersionString UNKNOWN_VERSION = VersionString.fromString("99*");

    private static final Path SYSTEM_JVM = Paths.get("jdks", "jdk-99").toAbsolutePath();

    private static final String SYSTEM_JVM_VENDOR = "Eclipse Adoptium";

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
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, fallback(systemLookups));

        //when
        final Optional<LocalJavaRuntime> runtime = selector.getJavaRuntime(UNKNOWN_VERSION, ANY_VENDOR, null, false);

        //than
        assertFalse(runtime.isPresent());
        assertEquals(0, systemLookups.get());
    }

    @Test
    void systemJvmIsFound() {
        //given
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, fallback(new AtomicInteger()));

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
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, fallback(new AtomicInteger()));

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
        assumeTrue(OperationSystem.getLocalSystem().getVariant32bit() != null, "no 32 bit variant of the local OS");
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, fallback(new AtomicInteger()));

        //when
        final Optional<LocalJavaRuntime> runtime = selector.getSystemJavaRuntime(UNKNOWN_VERSION, ANY_VENDOR, true);

        //than
        assertFalse(runtime.isPresent());
    }

    private static SystemJavaRuntimeFallback fallback(final AtomicInteger lookups) {
        final SystemRuntimeFinder finder = new SystemRuntimeFinder(Collections.emptyMap(), null) {
            @Override
            public List<Path> findOnPath() {
                lookups.incrementAndGet();
                return Collections.singletonList(SYSTEM_JVM);
            }

            @Override
            public Optional<Path> findInJavaHome() {
                return Optional.empty();
            }
        };
        return new SystemJavaRuntimeFallback(() -> finder,
                p -> LocalJavaRuntime.createPreInstalled("99.0.1", OperationSystem.getLocalSystem(), SYSTEM_JVM_VENDOR, p),
                p -> false);
    }
}
