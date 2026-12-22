package com.openwebstart.jvm.util;

import net.adoptopenjdk.icedteaweb.JavaSystemProperties;
import net.adoptopenjdk.icedteaweb.StringUtils;
import net.adoptopenjdk.icedteaweb.os.OsUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Utility methods for java homes.
 */
public final class JavaHomeUtils {

    private JavaHomeUtils() {
        // Utility class, do not instantiate.
    }

    /**
     * Compares two java homes. {@link Files#isSameFile} also handles different spellings of the same directory,
     * e.g. different case on Windows ({@code c:\openwebstart\jre} vs. {@code C:\OpenWebStart\jre}) or symbolic links.
     */
    public static boolean isSameJvm(final Path javaHome, final Path otherJavaHome) {
        if (javaHome == null || otherJavaHome == null) {
            return false;
        }
        try {
            return Files.isSameFile(javaHome, otherJavaHome);
        } catch (final IOException | SecurityException e) {
            final Path first = javaHome.toAbsolutePath().normalize();
            final Path second = otherJavaHome.toAbsolutePath().normalize();
            return OsUtil.isWindows() ? first.toString().equalsIgnoreCase(second.toString()) : first.equals(second);
        }
    }

    /**
     * @return the java home of the JVM running OpenWebStart (the JVM bundled with OpenWebStart),
     * or {@code null} if it cannot be determined
     */
    public static Path internalJavaHome() {
        try {
            final String javaHome = JavaSystemProperties.getJavaHome();
            return StringUtils.isBlank(javaHome) ? null : Paths.get(javaHome);
        } catch (final InvalidPathException e) {
            return null;
        }
    }

    /**
     * @return {@code true} if the given java home is the one of the JVM running OpenWebStart
     */
    public static boolean isInternalJvm(final Path javaHome) {
        return isSameJvm(internalJavaHome(), javaHome);
    }
}
