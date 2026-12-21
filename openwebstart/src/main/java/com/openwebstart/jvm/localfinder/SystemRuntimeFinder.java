package com.openwebstart.jvm.localfinder;

import net.adoptopenjdk.icedteaweb.JavaSystemProperties;
import net.adoptopenjdk.icedteaweb.StringUtils;
import net.adoptopenjdk.icedteaweb.logging.Logger;
import net.adoptopenjdk.icedteaweb.logging.LoggerFactory;
import net.adoptopenjdk.icedteaweb.os.OsUtil;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Finds the JVM installations referenced by the environment of the current process:
 * the JVM of the first {@code java} executable on the {@code PATH} and the JVM referenced by {@code JAVA_HOME}.
 * <p>
 * Only the java homes are determined (no JVM process is started). The JVM bundled with OpenWebStart is ignored:
 * the OWS launcher puts it at the beginning of the {@code PATH}, it is however not meant to run applications.
 */
public class SystemRuntimeFinder {

    private static final Logger LOG = LoggerFactory.getLogger(SystemRuntimeFinder.class);

    public static final String JAVA_HOME_ENV = "JAVA_HOME";
    public static final String PATH_ENV = "PATH";

    private static final String RELEASE_FILE = "release";
    private static final String JAVA_EXECUTABLE = OsUtil.isWindows() ? "java.exe" : "java";

    private final Map<String, String> env;
    private final Path internalJavaHome;

    /**
     * @param env              the environment variables to use
     * @param internalJavaHome the java home of the JVM bundled with OpenWebStart, may be {@code null}
     */
    public SystemRuntimeFinder(final Map<String, String> env, final Path internalJavaHome) {
        this.env = env == null ? Collections.emptyMap() : Collections.unmodifiableMap(new HashMap<>(env));
        this.internalJavaHome = internalJavaHome;
    }

    /**
     * @return a finder for the environment of the current process, ignoring the JVM running OpenWebStart
     */
    public static SystemRuntimeFinder fromSystem() {
        return new SystemRuntimeFinder(System.getenv(), internalJavaHome());
    }

    /**
     * Returns the java home of the first java executable on the {@code PATH} which belongs to a JVM installation.
     * Symbolic links are resolved (e.g. {@code /usr/bin/java} on Linux or the {@code javapath} folder of the Oracle
     * installer on Windows). Executables which do not belong to a JVM installation (no {@code release} file in the
     * java home, like the {@code /usr/bin/java} launcher stub on macOS) are skipped, as is the JVM bundled with OWS.
     */
    public Optional<Path> findOnPath() {
        LOG.info("Looking for JVM on {}", PATH_ENV);
        final String pathValue = getEnv(env, PATH_ENV);
        if (StringUtils.isBlank(pathValue)) {
            LOG.info("{} is not set", PATH_ENV);
            return Optional.empty();
        }
        for (final String entry : pathValue.split(Pattern.quote(File.pathSeparator))) {
            if (StringUtils.isBlank(entry)) {
                continue;
            }
            try {
                final Path java = Paths.get(unquote(entry)).resolve(JAVA_EXECUTABLE);
                if (!isJavaExecutable(java)) {
                    continue;
                }
                final Optional<Path> javaHome = javaHomeOfExecutable(java);
                if (!javaHome.isPresent()) {
                    LOG.info("Skipping '{}' on {} since it does not belong to a JVM installation", java, PATH_ENV);
                } else if (isSameJvm(javaHome.get(), internalJavaHome)) {
                    LOG.info("Skipping '{}' on {} since it is the JVM bundled with OpenWebStart", java, PATH_ENV);
                } else {
                    LOG.info("Found JVM '{}' on {} (java executable '{}')", javaHome.get(), PATH_ENV, java);
                    return javaHome;
                }
            } catch (final InvalidPathException e) {
                LOG.debug("Ignoring an invalid {} entry", PATH_ENV);
            }
        }
        LOG.info("No JVM found on {}", PATH_ENV);
        return Optional.empty();
    }

    /**
     * Returns the java home referenced by {@code JAVA_HOME} if it is a JVM installation other than the one bundled
     * with OWS.
     */
    public Optional<Path> findInJavaHome() {
        LOG.info("Looking for JVM in {}", JAVA_HOME_ENV);
        final String javaHomeValue = getEnv(env, JAVA_HOME_ENV);
        if (StringUtils.isBlank(javaHomeValue)) {
            LOG.info("{} is not set", JAVA_HOME_ENV);
            return Optional.empty();
        }
        final String value = unquote(javaHomeValue);
        try {
            final Path path = Paths.get(value).toAbsolutePath().normalize();
            if (!JdkFinder.isJavaHome(path)) {
                LOG.info("{} '{}' does not point to a JVM", JAVA_HOME_ENV, value);
                return Optional.empty();
            }
            if (isSameJvm(path, internalJavaHome)) {
                LOG.info("Ignoring {} '{}' since it is the JVM bundled with OpenWebStart", JAVA_HOME_ENV, value);
                return Optional.empty();
            }
            LOG.info("Found JVM '{}' in {}", path, JAVA_HOME_ENV);
            return Optional.of(path);
        } catch (final InvalidPathException e) {
            LOG.info("{} '{}' is not a valid path: {}", JAVA_HOME_ENV, value, e.getMessage());
            return Optional.empty();
        }
    }

    private static Optional<Path> javaHomeOfExecutable(final Path java) {
        try {
            final Path bin = java.toRealPath().getParent();
            if (bin == null || bin.getParent() == null || !"bin".equalsIgnoreCase(String.valueOf(bin.getFileName()))) {
                return Optional.empty();
            }
            final Path javaHome = bin.getParent().toAbsolutePath().normalize();
            if (JdkFinder.isJavaHome(javaHome) && Files.isRegularFile(javaHome.resolve(RELEASE_FILE))) {
                return Optional.of(javaHome);
            }
        } catch (final IOException e) {
            LOG.debug("Cannot resolve '{}': {}", java, e.getMessage());
        }
        return Optional.empty();
    }

    private static boolean isJavaExecutable(final Path java) {
        return Files.isRegularFile(java) && (OsUtil.isWindows() || Files.isExecutable(java));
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

    static Path internalJavaHome() {
        try {
            final String javaHome = JavaSystemProperties.getJavaHome();
            return StringUtils.isBlank(javaHome) ? null : Paths.get(javaHome);
        } catch (final InvalidPathException e) {
            return null;
        }
    }

    /**
     * Returns the value of an environment variable. The name of an environment variable differs between operating
     * systems (e.g. {@code Path} on Windows, {@code PATH} on Linux and macOS), hence the name is matched ignoring the
     * case if there is no exact match.
     */
    static String getEnv(final Map<String, String> env, final String name) {
        final String value = env.get(name);
        if (value != null) {
            return value;
        }
        return env.entrySet().stream()
                .filter(e -> e.getKey() != null && e.getKey().toUpperCase(Locale.ROOT).equals(name.toUpperCase(Locale.ROOT)))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse(null);
    }

    // on Windows values are sometimes surrounded by quotes
    private static String unquote(final String value) {
        return value.trim().replaceAll("^\"|\"$", "");
    }
}
