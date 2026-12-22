package com.openwebstart.jvm;

import com.openwebstart.jvm.localfinder.SystemRuntimeFinder;
import com.openwebstart.jvm.os.OperationSystem;
import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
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

import static com.openwebstart.jvm.RuntimeUpdateStrategy.NO_REMOTE;
import static com.openwebstart.jvm.runtimes.Vendor.ANY_VENDOR;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaRuntimeSelectorTest {

    // no runtime known to OWS has this version
    private static final VersionString UNKNOWN_VERSION = VersionString.fromString("99*");

    private static final Path SYSTEM_JVM = Paths.get("jdks", "jdk-99").toAbsolutePath();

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
    void systemJvmIsUsedIfNoLocalRuntimeIsFound() {
        //given
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, fallback(true));

        //when
        final Optional<LocalJavaRuntime> runtime = selector.getJavaRuntime(UNKNOWN_VERSION, ANY_VENDOR, null, false);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(SYSTEM_JVM, runtime.get().getJavaHome());
    }

    @Test
    void systemJvmIsNotUsedIfDisabled() {
        //given
        final JavaRuntimeSelector selector = new JavaRuntimeSelector(null, null, fallback(false));

        //when
        final Optional<LocalJavaRuntime> runtime = selector.getJavaRuntime(UNKNOWN_VERSION, ANY_VENDOR, null, false);

        //than
        assertFalse(runtime.isPresent());
    }

    private static SystemJavaRuntimeFallback fallback(final boolean enabled) {
        final SystemRuntimeFinder finder = new SystemRuntimeFinder(Collections.emptyMap(), null) {
            @Override
            public List<Path> findOnPath() {
                return Collections.singletonList(SYSTEM_JVM);
            }

            @Override
            public Optional<Path> findInJavaHome() {
                return Optional.empty();
            }
        };
        return new SystemJavaRuntimeFallback(() -> enabled, () -> finder,
                p -> LocalJavaRuntime.createPreInstalled("99.0.1", OperationSystem.getLocalSystem(), "Eclipse Adoptium", p),
                p -> false);
    }
}
