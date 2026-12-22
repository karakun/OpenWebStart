package com.openwebstart.jvm.util;

import net.adoptopenjdk.icedteaweb.os.OsUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Algorithm to find the java executable within a java home or a folder (e.g. an entry of the {@code PATH}).
 */
public class JavaExecutableFinder {

    private static final String JAVA = "java";
    private static final String JAVA_EXE = "java.exe";
    private static final String OS_SPECIFIC_JAVA = OsUtil.isWindows() ? JAVA_EXE : JAVA;
    private static final String OTHER_JAVA = OsUtil.isWindows() ? JAVA : JAVA_EXE;

    /**
     * Returns the java executable in the {@code bin} folder of the given java home.
     *
     * @throws IllegalStateException if the {@code bin} folder contains no java executable
     */
    public static String findJavaExecutable(final Path javaHome) {
        final Path bin = javaHome.resolve("bin");
        return findJavaExecutableInFolder(bin)
                .orElseThrow(() -> new IllegalStateException("no java executable found in " + bin))
                .toString();
    }

    /**
     * Returns the java executable located directly in the given folder (e.g. an entry of the {@code PATH}),
     * or empty if there is none. Never throws.
     * <p>
     * A java executable is a regular, executable file named {@code java} or {@code java.exe}. If a folder contains
     * both, the one of the current operating system is returned.
     */
    public static Optional<Path> findJavaExecutableInFolder(final Path folder) {
        return Stream.of(OS_SPECIFIC_JAVA, OTHER_JAVA)
                .map(folder::resolve)
                .filter(Files::isRegularFile)
                .filter(Files::isExecutable)
                .map(Path::toAbsolutePath)
                .map(Path::normalize)
                .findFirst();
    }
}
