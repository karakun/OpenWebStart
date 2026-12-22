package com.openwebstart.jvm.util;

import net.adoptopenjdk.icedteaweb.logging.Logger;
import net.adoptopenjdk.icedteaweb.logging.LoggerFactory;
import net.adoptopenjdk.icedteaweb.os.OsUtil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Algorithm to find the java executable within a java home or a folder (e.g. an entry of the {@code PATH}).
 */
public class JavaExecutableFinder {

    private static final Logger LOG = LoggerFactory.getLogger(JavaExecutableFinder.class);

    private static final String JAVA = "java";
    private static final String JAVA_EXE = "java.exe";
    private static final String OS_SPECIFIC_JAVA = OsUtil.isWindows() ? JAVA_EXE : JAVA;

    /**
     * Returns the java executable in the {@code bin} folder of the given java home.
     *
     * @throws IllegalStateException if the {@code bin} folder contains no java executable
     */
    public static String findJavaExecutable(final Path javaHome) {
        return findInFolder(javaHome.resolve("bin")).toString();
    }

    /**
     * Returns the java executable located directly in the given folder (e.g. an entry of the {@code PATH}),
     * or empty if there is none.
     */
    public static Optional<Path> findJavaExecutableInFolder(final Path folder) {
        try {
            return Optional.of(findInFolder(folder));
        } catch (final RuntimeException e) {
            LOG.debug("No java executable in '{}': {}", folder, e.getMessage());
            return Optional.empty();
        }
    }

    private static Path findInFolder(final Path folder) {
        final List<Path> candidates = Stream.of(JAVA, JAVA_EXE)
                .map(folder::resolve)
                .filter(Files::isRegularFile)
                .filter(Files::isExecutable)
                .map(Path::toAbsolutePath)
                .map(Path::normalize)
                .collect(Collectors.toList());

        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        // a folder may contain both 'java' and 'java.exe': use the one of the current OS
        return candidates.stream()
                .filter(path -> OS_SPECIFIC_JAVA.equals(String.valueOf(path.getFileName())))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("found " + candidates.size() + " java executables in " + folder));
    }
}
