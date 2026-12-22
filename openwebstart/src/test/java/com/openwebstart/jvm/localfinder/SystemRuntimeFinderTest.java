package com.openwebstart.jvm.localfinder;

import net.adoptopenjdk.icedteaweb.os.OsUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.openwebstart.jvm.localfinder.SystemRuntimeFinder.JAVA_HOME_ENV;
import static com.openwebstart.jvm.localfinder.SystemRuntimeFinder.PATH_ENV;
import static java.util.Arrays.asList;
import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class SystemRuntimeFinderTest {

    // JAVA_HOME

    @Test
    void javaHome_found(@TempDir Path javaHome) throws Exception {
        //given
        createJvm(javaHome);

        //when
        final List<Path> found = finder(null, javaHome.toString(), null).findAll();

        //than
        assertEquals(singletonList(javaHome.toAbsolutePath().normalize()), found);
    }

    @Test
    void javaHome_quotedValue(@TempDir Path javaHome) throws Exception {
        //given
        createJvm(javaHome);

        //when
        final List<Path> found = finder(null, " \"" + javaHome + "\" ", null).findAll();

        //than
        assertEquals(singletonList(javaHome.toAbsolutePath().normalize()), found);
    }

    @Test
    void javaHome_notSet() {
        assertEquals(emptyList(), finder(null, null, null).findAll());
        assertEquals(emptyList(), finder(null, "  ", null).findAll());
    }

    @Test
    void javaHome_noJvm(@TempDir Path javaHome) {
        assertEquals(emptyList(), finder(null, javaHome.toString(), null).findAll());
    }

    @Test
    void javaHome_withoutReleaseFileIsIgnored(@TempDir Path javaHome) throws Exception {
        //given
        // like JAVA_HOME=/usr on macOS: contains bin/java (the launcher stub) but is not a JVM installation
        createJavaBinary(javaHome);

        //when
        final List<Path> found = finder(null, javaHome.toString(), null).findAll();

        //than
        assertEquals(emptyList(), found);
    }

    @Test
    void javaHome_bundledJvmIsIgnored(@TempDir Path bundledJvm) throws Exception {
        //given
        createJvm(bundledJvm);

        //when
        final List<Path> found = finder(null, bundledJvm.toString(), bundledJvm).findAll();

        //than
        assertEquals(emptyList(), found);
    }

    @Test
    void javaHome_relativeIsIgnored(@TempDir Path tempDir) throws Exception {
        //given
        final Path jvm = createJvm(tempDir.resolve("jdk-17"));
        final Path workingDir = Paths.get("").toAbsolutePath();
        assumeTrue(workingDir.getRoot().equals(tempDir.getRoot()), "relative path requires the same file system root");
        final Path relativeJavaHome = workingDir.relativize(jvm);
        assertTrue(Files.isDirectory(relativeJavaHome), "relative JAVA_HOME must point to the JVM from the working directory");

        //when
        final List<Path> found = finder(null, relativeJavaHome.toString(), null).findAll();

        //than
        assertEquals(emptyList(), found);
    }

    // PATH

    @Test
    void path_found(@TempDir Path javaHome) throws Exception {
        //given
        createJvm(javaHome);
        final String path = String.join(File.pathSeparator, "", "  ", "\"" + javaHome.resolve("bin") + "\"");

        //when
        final List<Path> found = finder(path, null, null).findAll();

        //than
        assertEquals(singletonList(javaHome.toRealPath()), found);
    }

    @Test
    void path_allJvmsAreFoundInOrderOfPath(@TempDir Path tempDir) throws Exception {
        //given
        final Path first = createJvm(tempDir.resolve("jdk-17"));
        final Path second = createJvm(tempDir.resolve("jdk-11"));
        final String path = String.join(File.pathSeparator, first.resolve("bin").toString(), second.resolve("bin").toString());

        //when
        final List<Path> found = finder(path, null, null).findAll();

        //than
        assertEquals(asList(first.toRealPath(), second.toRealPath()), found);
    }

    @Test
    void path_jvmOnSeveralEntriesIsFoundOnce(@TempDir Path tempDir) throws Exception {
        //given
        final Path jvm = createJvm(tempDir.resolve("jdk-17"));
        final Path other = createJvm(tempDir.resolve("jdk-11"));
        final Path bin = jvm.resolve("bin");
        final String path = String.join(File.pathSeparator, bin.toString(), other.resolve("bin").toString(),
                bin.resolve("..").resolve("bin").toString());

        //when
        final List<Path> found = finder(path, null, null).findAll();

        //than
        assertEquals(asList(jvm.toRealPath(), other.toRealPath()), found);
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
        final List<Path> found = finder(path, null, null).findAll();

        //than
        assertEquals(singletonList(jvm.toRealPath()), found);
    }

    @Test
    void path_symlinkedJavaIsResolved(@TempDir Path tempDir) throws Exception {
        assumeFalse(OsUtil.isWindows());
        //given
        // like /usr/bin/java -> /etc/alternatives/java -> /usr/lib/jvm/<jdk>/bin/java on Linux
        final Path jvm = createJvm(tempDir.resolve("usr").resolve("lib").resolve("jvm").resolve("jdk-17"));
        final Path alternatives = Files.createDirectories(tempDir.resolve("etc").resolve("alternatives"));
        Files.createSymbolicLink(alternatives.resolve("java"), jvm.resolve("bin").resolve("java"));
        final Path usrBin = Files.createDirectories(tempDir.resolve("usr").resolve("bin"));
        Files.createSymbolicLink(usrBin.resolve("java"), alternatives.resolve("java"));

        //when
        final List<Path> found = finder(usrBin.toString(), null, null).findAll();

        //than
        assertEquals(singletonList(jvm.toRealPath()), found);
    }

    @Test
    void path_symlinkedJavaInFolderNotNamedBinIsResolved(@TempDir Path tempDir) throws Exception {
        assumeFalse(OsUtil.isWindows());
        //given
        // like the javapath folder of the Oracle installer on Windows
        final Path jvm = createJvm(tempDir.resolve("jre"));
        final Path javapath = Files.createDirectories(tempDir.resolve("javapath"));
        Files.createSymbolicLink(javapath.resolve("java"), jvm.resolve("bin").resolve("java"));

        //when
        final List<Path> found = finder(javapath.toString(), null, null).findAll();

        //than
        assertEquals(singletonList(jvm.toRealPath()), found);
    }

    @Test
    void path_relativeEntryIsIgnored(@TempDir Path tempDir) throws Exception {
        //given
        final Path relativeJvm = createJvm(tempDir.resolve("relative-jdk"));
        final Path jvm = createJvm(tempDir.resolve("jdk-17"));
        final Path workingDir = Paths.get("").toAbsolutePath();
        assumeTrue(workingDir.getRoot().equals(tempDir.getRoot()), "relative path requires the same file system root");
        final Path relativeBin = workingDir.relativize(relativeJvm.resolve("bin"));
        assertTrue(Files.isDirectory(relativeBin), "relative entry must point to the JVM from the working directory");
        final String path = String.join(File.pathSeparator, relativeBin.toString(), jvm.resolve("bin").toString());

        //when
        final List<Path> found = finder(path, null, null).findAll();

        //than
        assertEquals(singletonList(jvm.toRealPath()), found);
    }

    @Test
    void path_noJvm(@TempDir Path tempDir) {
        assertEquals(emptyList(), finder(tempDir.toString(), null, null).findAll());
        assertEquals(emptyList(), finder(null, null, null).findAll());
    }

    @Test
    void path_bundledJvmIsSkipped(@TempDir Path tempDir) throws Exception {
        //given
        // the OWS launcher puts its bundled JVM at the beginning of the PATH
        final Path bundledJvm = createJvm(tempDir.resolve("jre"));
        final Path jvm = createJvm(tempDir.resolve("jdk-17"));
        final String path = String.join(File.pathSeparator, bundledJvm.resolve("bin").toString(), jvm.resolve("bin").toString());

        //when
        final List<Path> found = finder(path, null, bundledJvm).findAll();

        //than
        assertEquals(singletonList(jvm.toRealPath()), found);
    }

    @Test
    void path_bundledJvmWithDifferentCaseIsSkippedOnWindows(@TempDir Path tempDir) throws Exception {
        assumeTrue(OsUtil.isWindows());
        //given
        final Path bundledJvm = createJvm(tempDir.resolve("jre"));
        final Path bundledJvmOtherCase = Paths.get(bundledJvm.toString().toUpperCase(Locale.ROOT));
        final String path = bundledJvm.resolve("bin").toString().toLowerCase(Locale.ROOT);

        //when
        final List<Path> found = finder(path, null, bundledJvmOtherCase).findAll();

        //than
        assertEquals(emptyList(), found);
    }

    // PATH and JAVA_HOME combined

    @Test
    void all_pathComesBeforeJavaHome(@TempDir Path tempDir) throws Exception {
        //given
        final Path onPath = createJvm(tempDir.resolve("jdk-17"));
        final Path inJavaHome = createJvm(tempDir.resolve("jdk-11"));

        //when
        final List<Path> found = finder(onPath.resolve("bin").toString(), inJavaHome.toString(), null).findAll();

        //than
        assertEquals(asList(onPath.toRealPath(), inJavaHome.toAbsolutePath().normalize()), found);
    }

    @Test
    void all_javaHomeSameAsJvmOnPathIsReturnedOnce(@TempDir Path tempDir) throws Exception {
        //given
        final Path first = createJvm(tempDir.resolve("jdk-17"));
        final Path second = createJvm(tempDir.resolve("jdk-11"));
        final String path = String.join(File.pathSeparator, first.resolve("bin").toString(), second.resolve("bin").toString());

        //when
        // JAVA_HOME points to the second JVM on the PATH, spelled differently
        final List<Path> found = finder(path, second.resolve("bin").resolve("..").toString(), null).findAll();

        //than
        assertEquals(asList(first.toRealPath(), second.toRealPath()), found);
    }

    @Test
    void all_nothingFound(@TempDir Path tempDir) {
        assertEquals(emptyList(), finder(tempDir.toString(), tempDir.toString(), null).findAll());
        assertEquals(emptyList(), finder(null, null, null).findAll());
    }

    // environment variables

    @Test
    void envNameIsMatchedIgnoringCase(@TempDir Path tempDir) throws Exception {
        //given
        final Path onPath = createJvm(tempDir.resolve("jdk-17"));
        final Path inJavaHome = createJvm(tempDir.resolve("jdk-11"));
        final Map<String, String> windowsEnv = new HashMap<>();
        windowsEnv.put("Path", onPath.resolve("bin").toString());
        windowsEnv.put("java_home", inJavaHome.toString());

        //when
        final List<Path> found = new SystemRuntimeFinder(windowsEnv, null).findAll();

        //than
        assertEquals(asList(onPath.toRealPath(), inJavaHome.toAbsolutePath().normalize()), found);
    }

    @Test
    void readEnv_matchesNameIgnoringCase() {
        //given
        final Map<String, String> windowsEnv = new HashMap<>();
        windowsEnv.put("Path", "C:\\jdk\\bin");
        windowsEnv.put("java_home", "C:\\jdk");
        final Map<String, String> unixEnv = new HashMap<>();
        unixEnv.put("PATH", "/usr/bin");
        unixEnv.put("path", "other");

        //when
        final SystemRuntimeFinder windowsFinder = new SystemRuntimeFinder(windowsEnv, null);
        final SystemRuntimeFinder unixFinder = new SystemRuntimeFinder(unixEnv, null);

        //than
        assertEquals(Optional.of("C:\\jdk\\bin"), windowsFinder.readEnv(PATH_ENV));
        assertEquals(Optional.of("C:\\jdk"), windowsFinder.readEnv(JAVA_HOME_ENV));
        assertEquals(Optional.of("/usr/bin"), unixFinder.readEnv(PATH_ENV));
        assertEquals(Optional.empty(), unixFinder.readEnv(JAVA_HOME_ENV));
    }

    @Test
    void readEnv_blankExactMatchDoesNotFallBackToOtherCase() {
        //given
        final Map<String, String> env = new HashMap<>();
        env.put("JAVA_HOME", "  ");
        env.put("java_home", "/opt/jdk");

        //when
        final SystemRuntimeFinder finder = new SystemRuntimeFinder(env, null);

        //than
        assertEquals(Optional.empty(), finder.readEnv(JAVA_HOME_ENV));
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
