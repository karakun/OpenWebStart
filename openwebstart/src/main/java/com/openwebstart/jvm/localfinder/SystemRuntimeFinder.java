package com.openwebstart.jvm.localfinder;

import com.openwebstart.jvm.util.JavaExecutableFinder;
import net.adoptopenjdk.icedteaweb.StringUtils;
import net.adoptopenjdk.icedteaweb.logging.Logger;
import net.adoptopenjdk.icedteaweb.logging.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static com.openwebstart.jvm.util.JavaHomeUtils.internalJavaHome;
import static com.openwebstart.jvm.util.JavaHomeUtils.isSameJvm;

/**
 * Finds the JVM installations referenced by the environment of the current process:
 * the JVMs of the {@code java} executables on the {@code PATH} and the JVM referenced by {@code JAVA_HOME}.
 * <p>
 * Only the java homes are determined (no JVM process is started). The JVM bundled with OpenWebStart is ignored:
 * the OWS launcher puts it at the beginning of the {@code PATH}, it is however not meant to run applications.
 */
public class SystemRuntimeFinder {

    private static final Logger LOG = LoggerFactory.getLogger(SystemRuntimeFinder.class);

    public static final String JAVA_HOME_ENV = "JAVA_HOME";
    public static final String PATH_ENV = "PATH";

    private static final String RELEASE_FILE = "release";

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
     * Returns the java homes of all JVM installations referenced by the environment, each JVM only once, in this order:
     * <ol>
     *     <li>the JVMs of the {@code java} executables on the {@code PATH}, in the order of the {@code PATH},
     *     so the JVM used when running {@code java} on the command line comes first</li>
     *     <li>the JVM referenced by {@code JAVA_HOME}, unless it is the same JVM as one on the {@code PATH}</li>
     * </ol>
     * Only JVM installations are returned (a {@code bin} folder with a java executable and a {@code release} file).
     * The JVM bundled with OWS is skipped, as are relative {@code PATH} entries and a relative {@code JAVA_HOME}.
     */
    public List<Path> findAll() {
        final List<Path> javaHomes = new ArrayList<>(findOnPath());
        findInJavaHome().ifPresent(javaHome -> {
            if (javaHomes.stream().anyMatch(found -> isSameJvm(found, javaHome))) {
                LOG.debug("Skipping '{}' from {} since it has already been found on {}", javaHome, JAVA_HOME_ENV, PATH_ENV);
            } else {
                javaHomes.add(javaHome);
            }
        });
        return javaHomes;
    }

    /**
     * Returns the java homes of all java executables on the {@code PATH} which belong to a JVM installation, in the
     * order of the {@code PATH}. A JVM reachable via several {@code PATH} entries is only returned once.
     * <p>
     * The java executable is looked up first and its symbolic links are resolved (e.g. {@code /usr/bin/java} on Linux
     * or the {@code javapath} folder of the Oracle installer on Windows). The java home is derived from the real
     * location of the executable, not from the {@code PATH} entry. Executables which do not belong to a JVM
     * installation are skipped, e.g. launcher stubs or shims which are real files rather than links (the
     * {@code /usr/bin/java} launcher stub on macOS, Scoop or Chocolatey). The JVM bundled with OWS is skipped as well.
     * Relative {@code PATH} entries are ignored since they depend on the working directory of OWS.
     */
    private List<Path> findOnPath() {
        final Optional<String> pathValue = readEnv(PATH_ENV);
        if (!pathValue.isPresent()) {
            return Collections.emptyList();
        }
        final List<Path> javaHomes = new ArrayList<>();
        for (final String entry : pathValue.get().split(Pattern.quote(File.pathSeparator))) {
            if (StringUtils.isBlank(entry)) {
                continue;
            }
            try {
                final String unquote = unquote(entry);
                LOG.debug("Looking for JVM in {} entry '{}'", PATH_ENV, unquote);
                final Path folder = Paths.get(unquote);
                if (!folder.isAbsolute()) {
                    LOG.debug("Ignoring relative {} entry '{}'", PATH_ENV, unquote);
                    continue;
                }
                final Optional<Path> javaHome = JavaExecutableFinder.findJavaExecutableInFolder(folder)
                        .flatMap(SystemRuntimeFinder::javaHomeOfExecutable)
                        .flatMap(this::validJvmInstallation);
                if (!javaHome.isPresent()) {
                    continue;
                }
                if (javaHomes.stream().anyMatch(found -> isSameJvm(found, javaHome.get()))) {
                    LOG.debug("Skipping '{}' since it has already been found on {}", javaHome.get(), PATH_ENV);
                } else {
                    LOG.info("Found JVM '{}' on {}", javaHome.get(), PATH_ENV);
                    javaHomes.add(javaHome.get());
                }
            } catch (final InvalidPathException e) {
                LOG.debug("Ignoring an invalid {} entry", PATH_ENV);
            }
        }
        if (javaHomes.isEmpty()) {
            LOG.info("No JVM found on {}", PATH_ENV);
        }
        return javaHomes;
    }

    /**
     * Returns the java home referenced by {@code JAVA_HOME} if it is a JVM installation other than the one bundled with OWS.
     * A relative {@code JAVA_HOME} is ignored since it depends on the working directory of OWS.
     */
    private Optional<Path> findInJavaHome() {
        final Optional<String> javaHomeValue = readEnv(JAVA_HOME_ENV);
        if (!javaHomeValue.isPresent()) {
            return Optional.empty();
        }
        final String value = unquote(javaHomeValue.get());
        LOG.debug("Looking for JVM in {} = {}", JAVA_HOME_ENV, value);
        try {
            final Path path = Paths.get(value);
            if (!path.isAbsolute()) {
                LOG.info("Ignoring relative {} '{}'", JAVA_HOME_ENV, value);
                return Optional.empty();
            }
            final Optional<Path> javaHome = validJvmInstallation(path.normalize());
            javaHome.ifPresent(home -> LOG.info("Found JVM '{}' in {}", home, JAVA_HOME_ENV));
            return javaHome;
        } catch (final InvalidPathException e) {
            LOG.info("{} '{}' is not a valid path: {}", JAVA_HOME_ENV, value, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Returns the value of an environment variable, or empty if it is not set or blank. The name of an environment
     * variable differs between operating systems (e.g. {@code Path} on Windows, {@code PATH} on Linux and macOS),
     * hence the name is matched ignoring the case if there is no exact match.
     */
    Optional<String> readEnv(final String name) {
        final String exactMatch = env.get(name);
        final Optional<String> value;
        if (exactMatch != null) {
            value = Optional.of(exactMatch)
                    .filter(StringUtils::isNotBlank);
        } else {
            value = env.entrySet().stream()
                    .filter(e -> name.equalsIgnoreCase(e.getKey()))
                    .findFirst()
                    .map(Map.Entry::getValue)
                    .filter(StringUtils::isNotBlank);
        }
        if (!value.isPresent()) {
            LOG.debug("{} is not set", name);
        }
        return value;
    }

    private Optional<Path> validJvmInstallation(final Path javaHome) {
        if (!JdkFinder.isJavaHome(javaHome)) {
            LOG.info("Skipping '{}' since it is not a Java home", javaHome);
            return Optional.empty();
        } else if (!Files.isRegularFile(javaHome.resolve(RELEASE_FILE))) {
            // a release file rules out folders which merely contain bin/java, like /usr on macOS (launcher stub)
            LOG.debug("Skipping '{}' since it is missing the release file", javaHome);
            return Optional.empty();
        } else if (isSameJvm(javaHome, internalJavaHome)) {
            LOG.debug("Skipping '{}' since it is the JVM bundled with OpenWebStart", javaHome);
            return Optional.empty();
        }
        return Optional.of(javaHome);
    }

    private static Optional<Path> javaHomeOfExecutable(final Path java) {
        try {
            final Path bin = java.toRealPath().getParent();
            if (bin == null || bin.getParent() == null || !"bin".equalsIgnoreCase(String.valueOf(bin.getFileName()))) {
                LOG.debug("Skipping '{}' on {} since it is not located in a bin folder", java, PATH_ENV);
                return Optional.empty();
            }
            return Optional.of(bin.getParent());
        } catch (final IOException e) {
            LOG.debug("Cannot resolve '{}': {}", java, e.getMessage());
            return Optional.empty();
        }
    }

    // on Windows values are sometimes surrounded by quotes
    private static String unquote(final String value) {
        return value.trim().replaceAll("^\"|\"$", "");
    }
}
