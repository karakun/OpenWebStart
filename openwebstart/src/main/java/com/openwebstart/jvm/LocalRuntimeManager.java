package com.openwebstart.jvm;

import com.openwebstart.config.OwsDefaultsProvider;
import com.openwebstart.func.Result;
import com.openwebstart.http.DownloadInputStream;
import com.openwebstart.http.HttpGetRequest;
import com.openwebstart.http.HttpResponse;
import com.openwebstart.jvm.json.CacheStore;
import com.openwebstart.jvm.json.JsonHandler;
import com.openwebstart.jvm.listener.RuntimeAddedListener;
import com.openwebstart.jvm.listener.RuntimeRemovedListener;
import com.openwebstart.jvm.listener.RuntimeUpdateListener;
import com.openwebstart.jvm.localfinder.JdkFinder;
import com.openwebstart.jvm.os.OperationSystem;
import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.RemoteJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import com.openwebstart.jvm.util.RuntimeVersionComparator;
import com.openwebstart.mimetype.MimeType;
import com.openwebstart.mimetype.MimeTypeInputStream;
import com.openwebstart.util.ExtractUtil;
import com.openwebstart.util.FolderFactory;
import com.openwebstart.util.Subscription;
import net.adoptopenjdk.icedteaweb.Assert;
import net.adoptopenjdk.icedteaweb.JavaSystemProperties;
import net.adoptopenjdk.icedteaweb.StringUtils;
import net.adoptopenjdk.icedteaweb.i18n.Translator;
import net.adoptopenjdk.icedteaweb.io.FileUtils;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionId;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.adoptopenjdk.icedteaweb.logging.Logger;
import net.adoptopenjdk.icedteaweb.logging.LoggerFactory;
import net.adoptopenjdk.icedteaweb.os.OsUtil;
import net.sourceforge.jnlp.config.DeploymentConfiguration;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.openwebstart.config.OwsDefaultsProvider.JVM_CACHE_CLEANUP_ENABLED;
import static com.openwebstart.jvm.runtimes.Vendor.ANY_VENDOR;
import static java.lang.Boolean.parseBoolean;
import static java.time.temporal.ChronoUnit.DAYS;
import static net.sourceforge.jnlp.runtime.JNLPRuntime.getConfiguration;

public final class LocalRuntimeManager {

    private static final Logger LOG = LoggerFactory.getLogger(LocalRuntimeManager.class);

    private static final LocalRuntimeManager INSTANCE = new LocalRuntimeManager();

    static final String JAVA_HOME_ENV = "JAVA_HOME";
    static final String PATH_ENV = "PATH";
    private static final String RELEASE_FILE = "release";
    private static final String JAVA_EXECUTABLE = OsUtil.isWindows() ? "java.exe" : "java";

    private final List<LocalJavaRuntime> runtimes = new CopyOnWriteArrayList<>();

    private final List<RuntimeRemovedListener> removedListeners = new CopyOnWriteArrayList<>();
    private final List<RuntimeAddedListener> addedListeners = new CopyOnWriteArrayList<>();
    private final List<RuntimeUpdateListener> updatedListeners = new CopyOnWriteArrayList<>();

    private final Lock jsonStoreLock = new ReentrantLock();

    private final AtomicBoolean firstTimeLoading = new AtomicBoolean(true);

    private LocalRuntimeManager() {
    }

    public List<LocalJavaRuntime> getAll() {
        return Collections.unmodifiableList(runtimes);
    }

    public Subscription addRuntimeAddedListener(final RuntimeAddedListener listener) {
        addedListeners.add(listener);
        return () -> addedListeners.remove(listener);
    }

    public Subscription addRuntimeRemovedListener(final RuntimeRemovedListener listener) {
        removedListeners.add(listener);
        return () -> removedListeners.remove(listener);
    }

    public Subscription addRuntimeUpdatedListener(final RuntimeUpdateListener listener) {
        updatedListeners.add(listener);
        return () -> updatedListeners.remove(listener);
    }

    private void saveRuntimes() {
        jsonStoreLock.lock();
        try {
            LOG.debug("Saving runtime cache to filesystem");
            final File cachePath = cacheBaseDir();
            if (!cachePath.exists()) {
                final boolean dirCreated = cachePath.mkdirs();
                if (!dirCreated) {
                    throw new IOException("Cannot create cache dir '" + cachePath + "'");
                }
            }
            final File jsonFile = new File(cachePath, RuntimeManagerConstants.JSON_STORE_FILENAME);
            if (jsonFile.exists() && !jsonFile.delete()) {
                // if the file is locked, try again after sometime
                LOG.debug("Could not delete {}. File maybe locked. Trying again.", RuntimeManagerConstants.JSON_STORE_FILENAME);
                try {
                    TimeUnit.SECONDS.sleep(1);
                } catch (InterruptedException ignored) {
                }
                if (jsonFile.exists() && !jsonFile.delete()) {
                    throw new IOException("Unable to delete old config file!");
                }
            }
            final CacheStore cacheStore = new CacheStore(runtimes);
            final String jsonString = JsonHandler.getInstance().toJson(cacheStore);
            FileUtils.saveFileUtf8(jsonString, jsonFile);
        } catch (final Exception e) {
            throw new RuntimeException("Error while saving JVM cache.", e);
        } finally {
            jsonStoreLock.unlock();
        }
    }

    /**
     * Load runtimes from filesystem into cache.
     * <p>
     * Do some housekeeping:
     * <ul>
     *     <li>Remove runtime if no longer present on the file system</li>
     *     <li>Remove runtime if it is considered as unused</li>
     * </ul>
     */
    void loadRuntimes(DeploymentConfiguration configuration) {
        LOG.debug("Loading runtime cache from filesystem");
        jsonStoreLock.lock();
        final File jsonFile = new File(cacheBaseDir(), RuntimeManagerConstants.JSON_STORE_FILENAME);
        try {
            clearInMemory();
            if (jsonFile.exists()) {
                final String content = FileUtils.loadFileAsUtf8String(jsonFile);
                final CacheStore cacheStore = JsonHandler.getInstance().fromJson(content, CacheStore.class);
                final List<LocalJavaRuntime> runtimesFromFile = cacheStore.getRuntimes();

                runtimesFromFile.forEach(this::loadIntoMemory);
                cleanupJvmCacheFile(runtimesFromFile);
            }

            final boolean isFirstTimeLoading = firstTimeLoading.getAndSet(false);
            if (isFirstTimeLoading) {
                findAndAddNewLocalRuntimes(configuration);
            }
        } catch (IOException e) {
            LOG.error("Could not load file: {}", jsonFile);
            throw new RuntimeException(e);
        } finally {
            jsonStoreLock.unlock();
        }
    }

    private void cleanupJvmCacheFile(List<LocalJavaRuntime> cacheFileContent) {
        final boolean jvmCleanupDisabled = !parseBoolean(getConfiguration().getProperty(JVM_CACHE_CLEANUP_ENABLED));
        if (jvmCleanupDisabled) {
            return;
        }

        cacheFileContent.stream()
                .filter(LocalJavaRuntime::isManaged)
                .filter(this::isUnused)
                .forEach(this::removeInMemory);

        if (!Objects.equals(cacheFileContent, runtimes)) {
            saveRuntimes();
        }
    }

    private boolean isUnused(final LocalJavaRuntime localJavaRuntime) {
        final int maxDaysUnusedInJvmCache = RuntimeManagerConfig.getMaxDaysUnusedInJvmCache();
        final LocalDateTime lastUsage = localJavaRuntime.getLastUsage();
        final long daysSinceLastUsage = DAYS.between(lastUsage, LocalDateTime.now());

        if (daysSinceLastUsage > maxDaysUnusedInJvmCache) {
            LOG.info("Runtime '{}' is unused as it has not been touched since {} days", localJavaRuntime.getJavaHome(), daysSinceLastUsage);
            return true;
        }
        return false;
    }

    private boolean isJvmMissing(final LocalJavaRuntime localJavaRuntime) {
        final Path javaHome = localJavaRuntime.getJavaHome();
        final Path javaRuntimePath = Paths.get(javaHome.toString(), "bin", OsUtil.isWindows() ? "java.exe" : "java");

        return !Files.exists(javaHome) || !Files.isDirectory(javaHome) || !Files.exists(javaRuntimePath);
    }

    private void loadIntoMemory(final LocalJavaRuntime localJavaRuntime) {
        if (localJavaRuntime == null || runtimes.contains(localJavaRuntime) || isJvmMissing(localJavaRuntime)) {
            return;
        }

        runtimes.add(localJavaRuntime);
        addedListeners.forEach(l -> l.onRuntimeAdded(localJavaRuntime));
    }

    private void clearInMemory() {
        LOG.debug("Clearing runtime cache");
        runtimes.forEach(r -> {
            if (runtimes.remove(r)) {
                removedListeners.forEach(l -> l.onRuntimeRemoved(r));
            }
        });
    }

    public void replace(final LocalJavaRuntime oldRuntime, final LocalJavaRuntime newRuntime) {
        LOG.debug("Replacing runtime definition with new one");

        Assert.requireNonNull(oldRuntime, "oldRuntime");
        Assert.requireNonNull(newRuntime, "newRuntime");

        if (!Objects.equals(oldRuntime.getJavaHome(), newRuntime.getJavaHome())) {
            throw new IllegalArgumentException("Can only replace a runtime with same JAVA_HOME");
        }

        if (!Objects.equals(oldRuntime.isManaged(), newRuntime.isManaged())) {
            throw new IllegalArgumentException("Cannot change managed state of runtime");
        }

        final int index = runtimes.indexOf(oldRuntime);
        if (index < 0) {
            throw new IllegalArgumentException("Item is not in collection!");
        }
        runtimes.remove(index);
        runtimes.add(index, newRuntime);
        updatedListeners.forEach(l -> l.onRuntimeUpdated(oldRuntime, newRuntime));

        saveRuntimes();
    }

    private void findAndAddNewLocalRuntimes(DeploymentConfiguration configuration) {
        final String searchOnStartValue = configuration.getProperty(OwsDefaultsProvider.SEARCH_FOR_LOCAL_JVM_ON_STARTUP);
        if (parseBoolean(searchOnStartValue)) {
            final List<LocalJavaRuntime> found = JdkFinder.findLocalRuntimes(configuration)
                    .stream()
                    .filter(Objects::nonNull)
                    .filter(Result::isSuccessful)
                    .map(Result::getResult)
                    .collect(Collectors.toList());

            addNewLocalJavaRuntime(found, s -> {});
        }
    }

    public int addNewLocalJavaRuntime(List<LocalJavaRuntime> newRuntimes, Consumer<String> errorMessageHandler) {
        Assert.requireNonNull(newRuntimes, "runtimes");
        int numAdded = 0;

        for (LocalJavaRuntime newRuntime : newRuntimes) {
            if (supportsVersionRange(newRuntime)) {
                try {
                    if (addNewRuntimeInMemory(newRuntime)) {
                        numAdded++;
                    }
                } catch (final Exception e) {
                    LOG.error("Error while adding local JDK at '" + newRuntime.getJavaHome() + "'", e);
                    errorMessageHandler.accept(Translator.getInstance().translate("jvmManager.error.jvmNotAdded"));
                }
            } else {
                LOG.error("JVM at '" + newRuntime.getJavaHome() + "' has unsupported version '" + newRuntime.getVersion() + "'. Allowed Range: '" + RuntimeManagerConfig.getSupportedVersionRange() + "'");
                errorMessageHandler.accept(Translator.getInstance().translate("jvmManager.error.versionOutOfRange"));
            }
        }
        if (numAdded > 0) {
            saveRuntimes();
        }
        return numAdded;
    }

    private boolean supportsVersionRange(final LocalJavaRuntime runtime) {
        Assert.requireNonNull(runtime, "runtime");
        final VersionId version = runtime.getVersion();
        return Optional.ofNullable(RuntimeManagerConfig.getSupportedVersionRange())
                .map(v -> v.contains(version))
                .orElse(true);
    }

    private boolean addNewRuntimeInMemory(final LocalJavaRuntime localJavaRuntime) {
        LOG.debug("Adding runtime definition");

        Assert.requireNonNull(localJavaRuntime, "localJavaRuntime");

        if (isJvmMissing(localJavaRuntime)) {
            throw new IllegalArgumentException("Cannot add invalid runtime with JAVAHOME=" + localJavaRuntime.getJavaHome());
        }

        if (runtimes.contains(localJavaRuntime)) {
            LOG.debug("Runtime already known - will not add");
            return false;
        }

        removeRuntimesByJavaHome(localJavaRuntime.getJavaHome());
        runtimes.add(localJavaRuntime);
        addedListeners.forEach(l -> l.onRuntimeAdded(localJavaRuntime));

        return true;
    }

    private void removeRuntimesByJavaHome(Path javaHome) {

        runtimes.stream()
                .filter(rt -> Objects.equals(rt.getJavaHome(), javaHome))
                .forEach(rt -> {
                    runtimes.remove(rt);
                    removedListeners.forEach(l -> l.onRuntimeRemoved(rt));
                });
    }

    public void remove(final LocalJavaRuntime localJavaRuntime) {
        Assert.requireNonNull(localJavaRuntime, "localJavaRuntime");

        LOG.debug("Removing runtime definition");

        if (removeInMemory(localJavaRuntime)) {
            saveRuntimes();
        }
    }

    public void removeAll(final List<LocalJavaRuntime> localJavaRuntimes) {
        Assert.requireNonNull(localJavaRuntimes, "localJavaRuntimes");

        LOG.debug("Removing all runtime definition");

        final long numRemoved = localJavaRuntimes.stream()
                .filter(this::removeInMemory)
                .count();

        if (numRemoved > 0) {
            saveRuntimes();
        }
    }

    private boolean removeInMemory(final LocalJavaRuntime localJavaRuntime) {
        if (runtimes.remove(localJavaRuntime)) {
            if (localJavaRuntime.isManaged()) {
                final Path runtimeDir = localJavaRuntime.getJavaHome();
                try {
                    FileUtils.recursiveDelete(runtimeDir.toFile(), cacheBaseDir());
                } catch (IOException e) {
                    LOG.warn("Error while removing JVM: " + e.getMessage(), e);
                }
            }

            removedListeners.forEach(l -> l.onRuntimeRemoved(localJavaRuntime));
            return true;
        }
        return false;
    }

    public static void touch(final LocalJavaRuntime currentRuntime) {
        final boolean jvmCleanupDisabled = !parseBoolean(getConfiguration().getProperty(JVM_CACHE_CLEANUP_ENABLED));
        final boolean isNotManagedByOws = !currentRuntime.isManaged();
        if (jvmCleanupDisabled || isNotManagedByOws) {
            LOG.debug("Runtime cache is currently read only, not saving.");
            return;
        }

        LocalJavaRuntime newRuntime = new LocalJavaRuntime(
                currentRuntime.getVersion().toString(),
                currentRuntime.getOperationSystem(),
                currentRuntime.getVendor().toString(),
                currentRuntime.getJavaHome(),
                LocalDateTime.now(),
                currentRuntime.isActive(),
                currentRuntime.isManaged()
        );

        LocalRuntimeManager.getInstance().replace(currentRuntime, newRuntime);
    }

    public static LocalRuntimeManager getInstance() {
        return INSTANCE;
    }

    LocalJavaRuntime install(final RemoteJavaRuntime remoteRuntime, final Consumer<DownloadInputStream> downloadConsumer) throws IOException {
        Assert.requireNonNull(remoteRuntime, "remoteRuntime");

        LOG.debug("Installing remote runtime {} on local cache", remoteRuntime);

        if (cannotInstallJvmOnLocalSystem(remoteRuntime)) {
            throw new IllegalArgumentException("Cannot install JVM for " + remoteRuntime.getOperationSystem().getDescription()
                    + " on " + OperationSystem.getLocalSystem().getDescription());
        }

        final FolderFactory folderFactory = new FolderFactory(cacheBasePath(), true);
        final String vendorName = remoteRuntime.getVendor().getShortName();
        final VersionId version = remoteRuntime.getVersion();
        final String architecture = remoteRuntime.getOperationSystem().getArchitectureName();
        final Path runtimePath = folderFactory.createSubFolder(vendorName + "_" + version + "_" + architecture);

        LOG.info("Runtime {} will be installed in {}", remoteRuntime.getHref(), runtimePath);

        final URL downloadRequest = remoteRuntime.getEndpoint();
        final HttpGetRequest request = new HttpGetRequest(downloadRequest);
        try (final HttpResponse response = request.handle()) {
            final DownloadInputStream inputStream = new DownloadInputStream(response);

            if (downloadConsumer != null) {
                downloadConsumer.accept(inputStream);
            }
            LOG.info("Trying to download and extract runtime {}", remoteRuntime.getHref());

            MimeTypeInputStream wrappedStream = new MimeTypeInputStream(inputStream);
            final MimeType mimeType = wrappedStream.getMimeType();
            if (MimeType.ZIP == mimeType) {
                LOG.info("Remote runtime is distributed as ZIP. Will extract it");
                ExtractUtil.unZip(wrappedStream, runtimePath);
            } else if (MimeType.GZIP == mimeType) {
                LOG.info("Remote runtime is distributed as GZIP. Will extract it");
                ExtractUtil.unTarGzip(wrappedStream, runtimePath); //We assume that GZIP is always a tar.gz
            } else {
                throw new IllegalStateException("The remote runtime is distributed in an unknown mimetype.");
            }
        } catch (final Exception e) {
            LOG.error("Error in runtime {} download: {}", remoteRuntime.getHref(), e.getMessage());
            try {
                FileUtils.recursiveDelete(runtimePath.toFile(), cacheBaseDir());
            } catch (IOException ex) {
                throw new IOException("Error in Download + Cannot delete directory", e);
            }
            throw new IOException("Error in runtime download", e);
        }
        LOG.info("Remote runtime {} successfully installed in {}", remoteRuntime.getHref(), runtimePath);
        final LocalJavaRuntime newRuntime = LocalJavaRuntime.createManaged(remoteRuntime, runtimePath);

        if (addNewRuntimeInMemory(newRuntime)) {
            saveRuntimes();
            return newRuntime;
        } else {
            return runtimes.stream()
                    .filter(rt -> Objects.equals(rt, newRuntime))
                    .findFirst()
                    .orElseThrow(() -> new RuntimeException("Cannot add local runtime and cannot find it in memory either. Please restart OpenWebStart"));
        }
    }

    private boolean cannotInstallJvmOnLocalSystem(RemoteJavaRuntime remoteRuntime) {
        return !canInstallJvmOnOS(remoteRuntime);
    }

    private boolean canInstallJvmOnOS(RemoteJavaRuntime remoteRuntime) {
        if (OperationSystem.getLocalSystem() == remoteRuntime.getOperationSystem()) {
            return true;
        }

        return OperationSystem.getLocalSystem().getVariant32bit() == remoteRuntime.getOperationSystem();
    }

    Optional<LocalJavaRuntime> getBestActiveRuntime(final VersionString versionString, final Vendor vendor, final OperationSystem operationSystem) {
        return findBestRuntime(versionString, vendor, operationSystem, true);
    }

    Optional<LocalJavaRuntime> getBestDeactivatedRuntime(final VersionString versionString, final Vendor vendor, final OperationSystem operationSystem) {
        return findBestRuntime(versionString, vendor, operationSystem, false);
    }

    private Optional<LocalJavaRuntime> findBestRuntime(VersionString versionString, Vendor vendor, OperationSystem operationSystem, boolean active) {
        Assert.requireNonNull(versionString, "versionString");
        Assert.requireNonNull(vendor, "vendor");
        Assert.requireNonNull(operationSystem, "operationSystem");

        LOG.debug("Trying to find local Java runtime. Requested version: '{}' Requested vendor: '{}' requested os: '{}' active: '{}'",
                versionString, vendor, operationSystem, active);

        return runtimes.stream()
                .filter(r -> r.isActive() == active)
                .filter(r -> matches(r, versionString, vendor, operationSystem))
                .max(new RuntimeVersionComparator(versionString));
    }

    private static boolean matches(LocalJavaRuntime runtime, VersionString versionString, Vendor vendor, OperationSystem operationSystem) {
        return (Objects.equals(vendor, ANY_VENDOR) || Objects.equals(vendor, runtime.getVendor()))
                && versionString.contains(runtime.getVersion())
                && Optional.ofNullable(RuntimeManagerConfig.getSupportedVersionRange()).map(v -> v.contains(runtime.getVersion())).orElse(true)
                && operationSystem == runtime.getOperationSystem();
    }

    /**
     * Last resort: checks whether the JVM found on the {@code PATH} or the one referenced by the {@code JAVA_HOME}
     * environment variable (in this order) matches the requested version, vendor and operating system (including the
     * supported version range from the configuration).
     * The {@code PATH} comes first since its JVM is the one used when running {@code java} on the command line.
     * The runtime is not added to the runtimes managed by OWS.
     * A JVM which is already known by OWS is ignored since it has already been considered (or was deactivated by the user).
     * The JVM bundled with OWS (the one running this code) is ignored as well: the OWS launcher puts it at the beginning
     * of the {@code PATH}, it is however not meant to run applications.
     */
    Optional<LocalJavaRuntime> getSystemRuntime(final VersionString versionString, final Vendor vendor, final OperationSystem operationSystem) {
        final Map<String, String> env = System.getenv();
        return getSystemRuntime(getEnv(env, PATH_ENV), getEnv(env, JAVA_HOME_ENV), internalJavaHome(),
                versionString, vendor, operationSystem, JdkFinder::getLocalJavaRuntime);
    }

    Optional<LocalJavaRuntime> getSystemRuntime(final String pathValue, final String javaHomeValue, final Path internalJavaHome,
                                                final VersionString versionString, final Vendor vendor,
                                                final OperationSystem operationSystem, final Function<Path, LocalJavaRuntime> runtimeDetector) {
        Assert.requireNonNull(versionString, "versionString");
        Assert.requireNonNull(vendor, "vendor");
        Assert.requireNonNull(operationSystem, "operationSystem");
        Assert.requireNonNull(runtimeDetector, "runtimeDetector");

        LOG.info("Looking for a JVM on {} and in {} matching version '{}', vendor '{}' and os '{}'",
                PATH_ENV, JAVA_HOME_ENV, versionString, vendor, operationSystem);

        final Optional<Path> fromPath = javaHomeFromPath(pathValue, internalJavaHome);
        final Optional<LocalJavaRuntime> pathRuntime = fromPath
                .flatMap(javaHome -> checkSystemRuntime(PATH_ENV, javaHome, versionString, vendor, operationSystem, runtimeDetector));
        if (pathRuntime.isPresent()) {
            return pathRuntime;
        }

        final Optional<Path> fromJavaHome = javaHomeFromJavaHome(javaHomeValue, internalJavaHome);
        if (fromJavaHome.isPresent() && fromPath.isPresent() && isSameJvm(fromPath.get(), fromJavaHome.get())) {
            LOG.info("JVM '{}' in {} is the same as the one on {} and has already been checked", fromJavaHome.get(), JAVA_HOME_ENV, PATH_ENV);
        } else {
            final Optional<LocalJavaRuntime> javaHomeRuntime = fromJavaHome
                    .flatMap(javaHome -> checkSystemRuntime(JAVA_HOME_ENV, javaHome, versionString, vendor, operationSystem, runtimeDetector));
            if (javaHomeRuntime.isPresent()) {
                return javaHomeRuntime;
            }
        }

        LOG.info("No JVM matching version '{}', vendor '{}' and os '{}' found on {} or in {}",
                versionString, vendor, operationSystem, PATH_ENV, JAVA_HOME_ENV);
        return Optional.empty();
    }

    private Optional<LocalJavaRuntime> checkSystemRuntime(final String source, final Path javaHome, final VersionString versionString, final Vendor vendor,
                                                          final OperationSystem operationSystem, final Function<Path, LocalJavaRuntime> runtimeDetector) {
        if (runtimes.stream().anyMatch(r -> isSameJvm(r.getJavaHome(), javaHome))) {
            LOG.info("JVM '{}' from {} is already known to OWS and has been considered before (or was deactivated), will not use it", javaHome, source);
            return Optional.empty();
        }

        try {
            final LocalJavaRuntime runtime = runtimeDetector.apply(javaHome);
            if (matches(runtime, versionString, vendor, operationSystem)) {
                LOG.info("JVM '{}' ({}) from {} matches requested version '{}', vendor '{}' and os '{}'",
                        javaHome, runtime, source, versionString, vendor, operationSystem);
                return Optional.of(runtime);
            }
            final String supportedRange = Optional.ofNullable(RuntimeManagerConfig.getSupportedVersionRange())
                    .map(range -> " or is outside the supported version range '" + range + "'")
                    .orElse("");
            LOG.info("JVM '{}' ({}) from {} does not match requested version '{}', vendor '{}' and os '{}'{}",
                    javaHome, runtime, source, versionString, vendor, operationSystem, supportedRange);
        } catch (final Exception e) {
            LOG.warn("Cannot use JVM '{}' from {}: {}", javaHome, source, e.getMessage());
        }
        return Optional.empty();
    }

    private static Optional<Path> javaHomeFromJavaHome(final String javaHomeValue, final Path internalJavaHome) {
        LOG.info("Looking for JVM in {}", JAVA_HOME_ENV);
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

    /**
     * Returns the java home of the first java executable on the {@code PATH} which belongs to a JVM installation.
     * Symbolic links are resolved (e.g. {@code /usr/bin/java} on Linux or the {@code javapath} folder of the Oracle
     * installer on Windows). Executables which do not belong to a JVM installation (no {@code release} file in the
     * java home, like the {@code /usr/bin/java} launcher stub on macOS) are skipped, as is the JVM bundled with OWS.
     */
    private static Optional<Path> javaHomeFromPath(final String pathValue, final Path internalJavaHome) {
        LOG.info("Looking for JVM on {}", PATH_ENV);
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
    static boolean isSameJvm(final Path javaHome, final Path otherJavaHome) {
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

    private static Path internalJavaHome() {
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

    boolean hasManagedRuntime(final VersionId versionId, final Vendor vendor, final OperationSystem os) {
        return LocalRuntimeManager.getInstance().getAll().stream()
                .filter(LocalJavaRuntime::isManaged)
                .filter(l -> Objects.equals(l.getVersion(), versionId))
                .filter(l -> Objects.equals(l.getVendor(), vendor))
                .anyMatch(l -> l.getOperationSystem() == os);
    }

    private File cacheBaseDir() {
        return cacheBasePath().toFile();
    }

    private Path cacheBasePath() {
        return RuntimeManagerConfig.getCachePath();
    }
}
