package com.openwebstart.jvm.localfinder;

import net.adoptopenjdk.icedteaweb.os.OsUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.openwebstart.jvm.localfinder.SystemRuntimeFinder.JAVA_HOME_ENV;
import static com.openwebstart.jvm.localfinder.SystemRuntimeFinder.PATH_ENV;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SystemRuntimeFinderTest {

    @Test
    void javaHome_found(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);

        //when
        final Optional<Path> found = finder(null, javaHome.toString(), null).findInJavaHome();

        //than
        assertEquals(Optional.of(javaHome.toAbsolutePath().normalize()), found);
    }

    @Test
    void javaHome_quotedValue(@TempDir Path javaHome) throws Exception {
        //given
        createJavaBinary(javaHome);

        //when
        final Optional<Path> found = finder(null, " \"" + javaHome + "\" ", null).findInJavaHome();

        //than
        assertTrue(found.isPresent());
    }

    @Test
    void javaHome_notSet() {
        assertFalse(finder(null, null, null).findInJavaHome().isPresent());
        assertFalse(finder(null, "  ", null).findInJavaHome().isPresent());
    }

    @Test
    void javaHome_noJvm(@TempDir Path javaHome) {
        assertFalse(finder(null, javaHome.toString(), null).findInJavaHome().isPresent());
    }

    @Test
    void javaHome_bundledJvmIsIgnored(@TempDir Path bundledJvm) throws Exception {
        //given
        createJvm(bundledJvm);

        //when
        final Optional<Path> found = finder(null, bundledJvm.toString(), bundledJvm).findInJavaHome();

        //than
        assertFalse(found.isPresent());
    }

    @Test
    void path_found(@TempDir Path javaHome) throws Exception {
        //given
        createJvm(javaHome);
        final String path = String.join(File.pathSeparator, "", "  ", "\"" + javaHome.resolve("bin") + "\"");

        //when
        final Optional<Path> found = finder(path, null, null).findOnPath();

        //than
        assertEquals(Optional.of(javaHome.toRealPath()), found);
    }

    @Test
    void path_firstJvmWins(@TempDir Path tempDir) throws Exception {
        //given
        final Path first = createJvm(tempDir.resolve("jdk-17"));
        final Path second = createJvm(tempDir.resolve("jdk-11"));
        final String path = String.join(File.pathSeparator, first.resolve("bin").toString(), second.resolve("bin").toString());

        //when
        final Optional<Path> found = finder(path, null, null).findOnPath();

        //than
        assertEquals(Optional.of(first.toRealPath()), found);
    }

    @Test
    void path_executableWithoutJvmInstallationIsSkipped(@TempDir Path tempDir) throws Exception {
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

        //when
        final Optional<Path> found = finder(path, null, null).findOnPath();

        //than
        assertEquals(Optional.of(jvm.toRealPath()), found);
    }

    @Test
    void path_noJvm(@TempDir Path tempDir) {
        assertFalse(finder(tempDir.toString(), null, null).findOnPath().isPresent());
        assertFalse(finder(null, null, null).findOnPath().isPresent());
    }

    @Test
    void path_bundledJvmIsSkipped(@TempDir Path tempDir) throws Exception {
        //given
        // the OWS launcher puts its bundled JVM at the beginning of the PATH
        final Path bundledJvm = createJvm(tempDir.resolve("jre"));
        final Path jvm = createJvm(tempDir.resolve("jdk-17"));
        final String path = String.join(File.pathSeparator, bundledJvm.resolve("bin").toString(), jvm.resolve("bin").toString());

        //when
        final Optional<Path> found = finder(path, null, bundledJvm).findOnPath();

        //than
        assertEquals(Optional.of(jvm.toRealPath()), found);
    }

    @Test
    void path_bundledJvmWithDifferentCaseIsSkippedOnWindows(@TempDir Path tempDir) throws Exception {
        assumeTrue(OsUtil.isWindows());
        //given
        final Path bundledJvm = createJvm(tempDir.resolve("jre"));
        final Path bundledJvmOtherCase = Paths.get(bundledJvm.toString().toUpperCase(Locale.ROOT));
        final String path = bundledJvm.resolve("bin").toString().toLowerCase(Locale.ROOT);

        //when
        final Optional<Path> found = finder(path, null, bundledJvmOtherCase).findOnPath();

        //than
        assertFalse(found.isPresent());
    }

    @Test
    void envNameIsMatchedIgnoringCase(@TempDir Path javaHome) throws Exception {
        //given
        createJvm(javaHome);
        final Map<String, String> windowsEnv = new HashMap<>();
        windowsEnv.put("Path", javaHome.resolve("bin").toString());
        windowsEnv.put("java_home", javaHome.toString());

        //when
        final SystemRuntimeFinder finder = new SystemRuntimeFinder(windowsEnv, null);

        //than
        assertTrue(finder.findOnPath().isPresent());
        assertTrue(finder.findInJavaHome().isPresent());
    }

    @Test
    void getEnv_matchesNameIgnoringCase() {
        //given
        final Map<String, String> windowsEnv = new HashMap<>();
        windowsEnv.put("Path", "C:\\jdk\\bin");
        windowsEnv.put("java_home", "C:\\jdk");
        final Map<String, String> unixEnv = new HashMap<>();
        unixEnv.put("PATH", "/usr/bin");
        unixEnv.put("path", "other");

        //than
        assertEquals("C:\\jdk\\bin", SystemRuntimeFinder.getEnv(windowsEnv, PATH_ENV));
        assertEquals("C:\\jdk", SystemRuntimeFinder.getEnv(windowsEnv, JAVA_HOME_ENV));
        assertEquals("/usr/bin", SystemRuntimeFinder.getEnv(unixEnv, PATH_ENV));
        assertNull(SystemRuntimeFinder.getEnv(unixEnv, JAVA_HOME_ENV));
    }

    @Test
    void isSameJvm(@TempDir Path tempDir) throws Exception {
        //given
        final Path jvm = createJvm(tempDir.resolve("jdk"));
        final Path other = createJvm(tempDir.resolve("other"));

        //than
        assertTrue(SystemRuntimeFinder.isSameJvm(jvm, jvm.resolve("bin").resolve("..")));
        assertFalse(SystemRuntimeFinder.isSameJvm(jvm, other));
        assertFalse(SystemRuntimeFinder.isSameJvm(jvm, null));
        assertFalse(SystemRuntimeFinder.isSameJvm(null, jvm));
    }

    private static SystemRuntimeFinder finder(final String path, final String javaHome, final Path internalJavaHome) {
        final Map<String, String> env = new HashMap<>();
        if (path != null) {
            env.put(PATH_ENV, path);
        }
        if (javaHome != null) {
            env.put(JAVA_HOME_ENV, javaHome);
        }
        return new SystemRuntimeFinder(env, internalJavaHome);
    }

    static Path createJvm(final Path javaHome) throws Exception {
        createJavaBinary(javaHome);
        Files.createFile(javaHome.resolve("release"));
        return javaHome;
    }

    static void createJavaBinary(final Path javaHome) throws Exception {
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
