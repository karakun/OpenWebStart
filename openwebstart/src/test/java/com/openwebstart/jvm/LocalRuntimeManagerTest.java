package com.openwebstart.jvm;

import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import net.adoptopenjdk.icedteaweb.io.FileUtils;
import net.adoptopenjdk.icedteaweb.io.IOUtils;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionId;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.adoptopenjdk.icedteaweb.os.OsUtil;
import net.sourceforge.jnlp.config.DeploymentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileInputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static com.openwebstart.jvm.os.OperationSystem.ARM32;
import static com.openwebstart.jvm.os.OperationSystem.MAC64;
import static com.openwebstart.jvm.runtimes.Vendor.ANY_VENDOR;
import static com.openwebstart.jvm.runtimes.Vendor.ECLIPSE;
import static com.openwebstart.jvm.runtimes.Vendor.ORACLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static com.openwebstart.jvm.os.OperationSystem.WIN64;

public class LocalRuntimeManagerTest {

    private static final VersionId VERSION_1_8_219 = VersionId.fromString("1.8.219");
    private static final VersionId VERSION_1_8_220 = VersionId.fromString("1.8.220");
    private static final VersionId VERSION_11_0_1 = VersionId.fromString("11.0.1");

    @BeforeEach
    public void init() throws Exception {
        final URL cacheFolderUrl = LocalRuntimeManagerTest.class.getResource("test-cache");
        final Path cacheFolder = Paths.get(cacheFolderUrl.toURI());

        final File cacheConfigTemplateFile = new File(cacheFolder.toFile(), "cache.template.json");
        final File cacheConfigFile = new File(cacheFolder.toFile(), "cache.json");

        if (cacheConfigFile.exists()) {
            assertTrue(cacheConfigFile.delete());
        }

        final FileInputStream templateInputStream = new FileInputStream(cacheConfigTemplateFile);
        final String content = IOUtils.readContentAsUtf8String(templateInputStream);
        final String cacheConfig = content.replace("{CACHE_FOLDER}", cacheFolder.toUri().toString());
        FileUtils.saveFileUtf8(cacheConfig, cacheConfigFile);


        RuntimeManagerConfig.setDefaultVendor(null);
        RuntimeManagerConfig.setSupportedVersionRange(null);


        RuntimeManagerConfig.setCachePath(cacheFolder);
        LocalRuntimeManager.getInstance().loadRuntimes(new DeploymentConfiguration());
    }

    @AfterEach
    public void reset() {
        RuntimeManagerConfig.setDefaultVendor(null);
        RuntimeManagerConfig.setSupportedVersionRange(null);
    }

    @Test
    public void checkBestActiveRuntime_1() {
        //given
        final VersionString versionString = VersionString.fromString("1.8*");

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance().getBestActiveRuntime(versionString, ANY_VENDOR, MAC64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VERSION_1_8_220, runtime.get().getVersion());
        assertEquals(ECLIPSE, runtime.get().getVendor());
        assertEquals(MAC64, runtime.get().getOperationSystem());
        assertTrue(runtime.get().isManaged());
        assertTrue(runtime.get().isActive());
    }

    @Test
    public void checkBestActiveRuntime_2() {
        //given
        final VersionString versionString = VersionString.fromString("1.8+");

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance().getBestActiveRuntime(versionString, ANY_VENDOR, MAC64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VERSION_11_0_1, runtime.get().getVersion());
        assertEquals(ECLIPSE, runtime.get().getVendor());
        assertEquals(MAC64, runtime.get().getOperationSystem());
        assertTrue(runtime.get().isManaged());
        assertTrue(runtime.get().isActive());
    }

    @Test
    public void checkBestActiveRuntime_3() {
        //given
        final VersionString versionString = VersionString.fromString("1.8*");

        //when
        LocalRuntimeManager.getInstance().getAll().stream()
                .filter(r -> Objects.equals(r.getVersion(), VERSION_1_8_220))
                .forEach(r -> {
                    final LocalJavaRuntime modified = r.getDeactivatedCopy();
                    LocalRuntimeManager.getInstance().replace(r, modified);
                });
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance().getBestActiveRuntime(versionString, ANY_VENDOR, MAC64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VERSION_1_8_219, runtime.get().getVersion());
        assertEquals(ORACLE, runtime.get().getVendor());
        assertEquals(MAC64, runtime.get().getOperationSystem());
        assertTrue(runtime.get().isManaged());
        assertTrue(runtime.get().isActive());
    }

    @Test
    public void checkBestActiveRuntime_4() {
        //given
        VersionString versionString = VersionString.fromString("1.8*");

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance().getBestActiveRuntime(versionString, ORACLE, MAC64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VERSION_1_8_219, runtime.get().getVersion());
        assertEquals(ORACLE, runtime.get().getVendor());
        assertEquals(MAC64, runtime.get().getOperationSystem());
        assertTrue(runtime.get().isManaged());
        assertTrue(runtime.get().isActive());
    }

    @Test
    public void checkBestActiveRuntime_5() {
        //given
        final VersionString versionString = VersionString.fromString("1.8+");

        //when
        RuntimeManagerConfig.setSupportedVersionRange(VersionString.fromString("1.8*"));
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance().getBestActiveRuntime(versionString, ANY_VENDOR, MAC64);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VERSION_1_8_220, runtime.get().getVersion());
        assertEquals(ECLIPSE, runtime.get().getVendor());
        assertEquals(MAC64, runtime.get().getOperationSystem());
        assertTrue(runtime.get().isManaged());
        assertTrue(runtime.get().isActive());
    }

    @Test
    public void checkBestActiveRuntime_8() {
        //given
        VersionString versionString = VersionString.fromString("1.8*");
        Vendor vendor = Vendor.fromString("not_found");

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance().getBestActiveRuntime(versionString, vendor, MAC64);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void checkBestActiveRuntime_9() {
        //given
        VersionString versionString = VersionString.fromString("1.8*");

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance().getBestActiveRuntime(versionString, ANY_VENDOR, ARM32);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void checkBestActiveRuntime_10() {
        //given
        VersionString versionString = VersionString.fromString("20*");

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance().getBestActiveRuntime(versionString, ANY_VENDOR, MAC64);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void javaHomeRuntime_matching(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);
        final Function<Path, LocalJavaRuntime> detector = path -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", path);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, javaHome.toString(), null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VERSION_11_0_1, runtime.get().getVersion());
        assertEquals(javaHome.toAbsolutePath().normalize(), runtime.get().getJavaHome());
        assertFalse(runtime.get().isManaged());
        assertFalse(LocalRuntimeManager.getInstance().getAll().contains(runtime.get()));
    }

    @Test
    public void javaHomeRuntime_quotedValue(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);
        final Function<Path, LocalJavaRuntime> detector = path -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", path);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, " \"" + javaHome + "\" ", null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertTrue(runtime.isPresent());
    }

    @Test
    public void javaHomeRuntime_versionDoesNotMatch(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);
        final Function<Path, LocalJavaRuntime> detector = path -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", path);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, javaHome.toString(), null, VersionString.fromString("1.8*"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void javaHomeRuntime_vendorDoesNotMatch(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);
        final Function<Path, LocalJavaRuntime> detector = path -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", path);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, javaHome.toString(), null, VersionString.fromString("11+"), ORACLE, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void javaHomeRuntime_osDoesNotMatch(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);
        final Function<Path, LocalJavaRuntime> detector = path -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", path);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, javaHome.toString(), null, VersionString.fromString("11+"), ANY_VENDOR, WIN64.getVariant32bit(), detector);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void javaHomeRuntime_outsideSupportedVersionRange(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);
        RuntimeManagerConfig.setSupportedVersionRange(VersionString.fromString("17+"));
        final Function<Path, LocalJavaRuntime> detector = path -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", path);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, javaHome.toString(), null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void javaHomeRuntime_notSet() {
        //given
        final AtomicBoolean detectorCalled = new AtomicBoolean(false);
        final Function<Path, LocalJavaRuntime> detector = path -> {
            detectorCalled.set(true);
            return LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", path);
        };

        //when
        final Optional<LocalJavaRuntime> runtimeNull = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, null, null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);
        final Optional<LocalJavaRuntime> runtimeBlank = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, "  ", null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtimeNull.isPresent());
        assertFalse(runtimeBlank.isPresent());
        assertFalse(detectorCalled.get());
    }

    @Test
    public void javaHomeRuntime_noJvmInJavaHome(@TempDir Path javaHome) {
        //given
        final AtomicBoolean detectorCalled = new AtomicBoolean(false);
        final Function<Path, LocalJavaRuntime> detector = path -> {
            detectorCalled.set(true);
            return LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", path);
        };

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, javaHome.toString(), null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
        assertFalse(detectorCalled.get());
    }

    @Test
    public void javaHomeRuntime_detectionFails(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);
        final Function<Path, LocalJavaRuntime> detector = path -> {
            throw new IllegalStateException("cannot read properties");
        };

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, javaHome.toString(), null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void javaHomeRuntime_alreadyKnownRuntimeIsIgnored() {
        //given
        final LocalJavaRuntime knownRuntime = LocalRuntimeManager.getInstance().getAll().get(0);
        final AtomicBoolean detectorCalled = new AtomicBoolean(false);
        final Function<Path, LocalJavaRuntime> detector = path -> {
            detectorCalled.set(true);
            return knownRuntime;
        };

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, knownRuntime.getJavaHome().toString(), null, VersionString.fromString("1.8+"), ANY_VENDOR, knownRuntime.getOperationSystem(), detector);

        //than
        assertFalse(runtime.isPresent());
        assertFalse(detectorCalled.get());
    }

    @Test
    public void pathRuntime_matching(@TempDir Path javaHome) throws Exception {
        //given
        createJvm(javaHome);
        final String path = String.join(File.pathSeparator, "", "  ", "\"" + javaHome.resolve("bin") + "\"");
        final Function<Path, LocalJavaRuntime> detector = p -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", p);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(path, null, null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(javaHome.toRealPath(), runtime.get().getJavaHome());
    }

    @Test
    public void pathRuntime_isPreferredOverJavaHome(@TempDir Path tempDir) throws Exception {
        //given
        final Path pathJvm = createJvm(tempDir.resolve("jdk-17"));
        final Path javaHomeJvm = createJvm(tempDir.resolve("jdk-11"));
        final Function<Path, LocalJavaRuntime> detector = p -> LocalJavaRuntime.createPreInstalled(
                p.getFileName().toString().equals("jdk-17") ? "17.0.2" : "11.0.1", WIN64, "Eclipse Adoptium", p);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(pathJvm.resolve("bin").toString(), javaHomeJvm.toString(), null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VersionId.fromString("17.0.2"), runtime.get().getVersion());
    }

    @Test
    public void pathRuntime_javaHomeIsUsedIfPathDoesNotMatch(@TempDir Path tempDir) throws Exception {
        //given
        final Path pathJvm = createJvm(tempDir.resolve("jdk-17"));
        final Path javaHomeJvm = createJvm(tempDir.resolve("jdk-11"));
        final Function<Path, LocalJavaRuntime> detector = p -> LocalJavaRuntime.createPreInstalled(
                p.getFileName().toString().equals("jdk-17") ? "17.0.2" : "11.0.1", WIN64, "Eclipse Adoptium", p);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(pathJvm.resolve("bin").toString(), javaHomeJvm.toString(), null, VersionString.fromString("11*"), ANY_VENDOR, WIN64, detector);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(VERSION_11_0_1, runtime.get().getVersion());
    }

    @Test
    public void pathRuntime_sameJvmInPathAndJavaHomeIsCheckedOnce(@TempDir Path javaHome) throws Exception {
        //given
        createJvm(javaHome);
        final AtomicInteger detectorCalls = new AtomicInteger();
        final Function<Path, LocalJavaRuntime> detector = p -> {
            detectorCalls.incrementAndGet();
            return LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", p);
        };

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(javaHome.resolve("bin").toString(), javaHome.toRealPath().toString(), null, VersionString.fromString("1.8*"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
        assertEquals(1, detectorCalls.get());
    }

    @Test
    public void pathRuntime_executableWithoutJvmInstallationIsSkipped(@TempDir Path tempDir) throws Exception {
        //given
        // like /usr/bin/java on macOS: a java launcher which is not part of a JVM installation (no release file)
        final Path launcherStub = tempDir.resolve("usr");
        createJavaBinary(launcherStub);
        // java executable not located in a bin folder
        final Path otherDir = Files.createDirectories(tempDir.resolve("tools"));
        createExecutable(otherDir.resolve("java"));
        createExecutable(otherDir.resolve("java.exe"));
        final Path jvm = createJvm(tempDir.resolve("jdk-11"));
        final String path = String.join(File.pathSeparator, launcherStub.resolve("bin").toString(), otherDir.toString(), jvm.resolve("bin").toString());
        final Function<Path, LocalJavaRuntime> detector = p -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", p);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(path, null, null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(jvm.toRealPath(), runtime.get().getJavaHome());
    }

    @Test
    public void pathRuntime_noJvmOnPath(@TempDir Path tempDir) {
        //given
        final AtomicBoolean detectorCalled = new AtomicBoolean(false);
        final Function<Path, LocalJavaRuntime> detector = p -> {
            detectorCalled.set(true);
            return LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", p);
        };

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(tempDir.toString(), "", null, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
        assertFalse(detectorCalled.get());
    }

    private static Path createJvm(final Path javaHome) throws Exception {
        createJavaBinary(javaHome);
        Files.createFile(javaHome.resolve("release"));
        return javaHome;
    }

    @Test
    public void pathRuntime_bundledJvmIsSkipped(@TempDir Path tempDir) throws Exception {
        //given
        // the OWS launcher puts its bundled JVM at the beginning of the PATH
        final Path bundledJvm = createJvm(tempDir.resolve("jre"));
        final Path jvm = createJvm(tempDir.resolve("jdk-17"));
        final String path = String.join(File.pathSeparator, bundledJvm.resolve("bin").toString(), jvm.resolve("bin").toString());
        final Function<Path, LocalJavaRuntime> detector = p -> LocalJavaRuntime.createPreInstalled(
                p.getFileName().toString().equals("jdk-17") ? "17.0.9" : "11.0.1", WIN64, "Eclipse Adoptium", p);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(path, null, bundledJvm, VersionString.fromString("17*"), ANY_VENDOR, WIN64, detector);

        //than
        assertTrue(runtime.isPresent());
        assertEquals(jvm.toRealPath(), runtime.get().getJavaHome());
    }

    @Test
    public void pathRuntime_bundledJvmWithDifferentCaseIsSkippedOnWindows(@TempDir Path tempDir) throws Exception {
        assumeTrue(OsUtil.isWindows());
        //given
        final Path bundledJvm = createJvm(tempDir.resolve("jre"));
        final Path bundledJvmOtherCase = Paths.get(bundledJvm.toString().toUpperCase(Locale.ROOT));
        final Function<Path, LocalJavaRuntime> detector = p -> LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", p);

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(bundledJvm.resolve("bin").toString().toLowerCase(Locale.ROOT), null, bundledJvmOtherCase,
                        VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
    }

    @Test
    public void javaHomeRuntime_bundledJvmIsIgnored(@TempDir Path bundledJvm) throws Exception {
        //given
        createJvm(bundledJvm);
        final AtomicBoolean detectorCalled = new AtomicBoolean(false);
        final Function<Path, LocalJavaRuntime> detector = p -> {
            detectorCalled.set(true);
            return LocalJavaRuntime.createPreInstalled("11.0.1", WIN64, "Eclipse Adoptium", p);
        };

        //when
        final Optional<LocalJavaRuntime> runtime = LocalRuntimeManager.getInstance()
                .getSystemRuntime(null, bundledJvm.toString(), bundledJvm, VersionString.fromString("11+"), ANY_VENDOR, WIN64, detector);

        //than
        assertFalse(runtime.isPresent());
        assertFalse(detectorCalled.get());
    }

    @Test
    public void getEnv_matchesNameIgnoringCase() {
        //given
        final Map<String, String> windowsEnv = new HashMap<>();
        windowsEnv.put("Path", "C:\\jdk\\bin");
        windowsEnv.put("java_home", "C:\\jdk");
        final Map<String, String> unixEnv = new HashMap<>();
        unixEnv.put("PATH", "/usr/bin");
        unixEnv.put("path", "other");

        //than
        assertEquals("C:\\jdk\\bin", LocalRuntimeManager.getEnv(windowsEnv, LocalRuntimeManager.PATH_ENV));
        assertEquals("C:\\jdk", LocalRuntimeManager.getEnv(windowsEnv, LocalRuntimeManager.JAVA_HOME_ENV));
        assertEquals("/usr/bin", LocalRuntimeManager.getEnv(unixEnv, LocalRuntimeManager.PATH_ENV));
        assertNull(LocalRuntimeManager.getEnv(unixEnv, LocalRuntimeManager.JAVA_HOME_ENV));
    }

    @Test
    public void isSameJvm(@TempDir Path tempDir) throws Exception {
        //given
        final Path jvm = createJvm(tempDir.resolve("jdk"));
        final Path other = createJvm(tempDir.resolve("other"));

        //than
        assertTrue(LocalRuntimeManager.isSameJvm(jvm, jvm.resolve("bin").resolve("..")));
        assertFalse(LocalRuntimeManager.isSameJvm(jvm, other));
        assertFalse(LocalRuntimeManager.isSameJvm(jvm, null));
        assertFalse(LocalRuntimeManager.isSameJvm(null, jvm));
    }

    private static void createJavaBinary(final Path javaHome) throws Exception {
        final Path bin = Files.createDirectories(javaHome.resolve("bin"));
        // the name of the executable depends on the OS
        createExecutable(bin.resolve("java"));
        createExecutable(bin.resolve("java.exe"));
    }

    private static void createExecutable(final Path file) throws Exception {
        if (!Files.exists(file)) {
            Files.createFile(file);
        }
        assertTrue(file.toFile().setExecutable(true));
    }
}
