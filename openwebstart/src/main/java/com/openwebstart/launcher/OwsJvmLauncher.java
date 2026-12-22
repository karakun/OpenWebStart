package com.openwebstart.launcher;

import com.openwebstart.config.OwsDefaultsProvider;
import com.openwebstart.install4j.Install4JUtils;
import com.openwebstart.jvm.LocalRuntimeManager;
import com.openwebstart.jvm.RuntimeManagerConfig;
import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import com.openwebstart.jvm.ui.dialogs.DialogFactory;
import com.openwebstart.jvm.util.JavaExecutableFinder;
import com.openwebstart.jvm.util.JvmVersionUtils;
import com.openwebstart.ui.Notifications;
import net.adoptopenjdk.icedteaweb.Assert;
import net.adoptopenjdk.icedteaweb.ProcessUtils;
import net.adoptopenjdk.icedteaweb.StringUtils;
import net.adoptopenjdk.icedteaweb.commandline.CommandLineOptions;
import net.adoptopenjdk.icedteaweb.i18n.Translator;
import net.adoptopenjdk.icedteaweb.jnlp.element.resource.JREDesc;
import net.adoptopenjdk.icedteaweb.jnlp.element.security.ApplicationPermissionLevel;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionId;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.adoptopenjdk.icedteaweb.jvm.JvmUtils;
import net.adoptopenjdk.icedteaweb.launch.JvmLauncher;
import net.adoptopenjdk.icedteaweb.logging.Logger;
import net.adoptopenjdk.icedteaweb.logging.LoggerFactory;
import net.adoptopenjdk.icedteaweb.xmlparser.ParseException;
import net.sourceforge.jnlp.JNLPFile;
import net.sourceforge.jnlp.config.ConfigurationConstants;
import net.sourceforge.jnlp.config.DeploymentConfiguration;
import net.sourceforge.jnlp.config.PathsAndFiles;
import net.sourceforge.jnlp.runtime.ApplicationInstance;
import net.sourceforge.jnlp.runtime.Boot;
import net.sourceforge.jnlp.runtime.JNLPRuntime;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.openwebstart.debug.DebugParameterHelper.getRemoteDebugParameters;
import static com.openwebstart.util.PathQuoteUtil.quoteIfRequired;
import static java.util.Arrays.asList;
import static net.adoptopenjdk.icedteaweb.IcedTeaWebConstants.ICEDTEA_WEB_SPLASH;
import static net.adoptopenjdk.icedteaweb.IcedTeaWebConstants.JAVAWS;
import static net.adoptopenjdk.icedteaweb.IcedTeaWebConstants.NO_SPLASH;
import static net.adoptopenjdk.icedteaweb.JavaSystemPropertiesConstants.ITW_BIN_LOCATION;
import static net.sourceforge.jnlp.util.logging.FileLog.LOG_POSTFIX_ENV;
import static net.sourceforge.jnlp.util.logging.FileLog.LOG_PREFIX_ENV;
import static net.sourceforge.jnlp.util.logging.FileLog.getLogFileNamePrefix;

/**
 * Launches OWS with a JNLP in a matching JRE.
 */
public class OwsJvmLauncher implements JvmLauncher {
    private static final Logger LOG = LoggerFactory.getLogger(OwsJvmLauncher.class);

    public static final String JAVAWS_VM_ARGS = "JAVAWS_VM_ARGS";

    private static final String INSTALL_4_J_EXE_DIR = "install4j.exeDir";
    private static final String INSTALL_4_J_APP_DIR = "install4j.appDir";
    private static final VersionString JAVA_1_8 = VersionString.fromString("1.8*");
    private static final VersionString JAVA_9_OR_GREATER = VersionString.fromString("9+");
    private static final VersionString JAVA_18_OR_GREATER = VersionString.fromString("18+");
    private static final VersionString JAVA_24_OR_GREATER = VersionString.fromString("24+");
    public static final String JVMARGS_FOR_CURRENT_JNLPFILE = "ows.jvmargs.for.";

    private final JavaRuntimeProvider javaRuntimeProvider;

    public OwsJvmLauncher(JavaRuntimeProvider javaRuntimeProvider) {
        this.javaRuntimeProvider = javaRuntimeProvider;
    }

    @Override
    public void launchExternal(final JNLPFile jnlpFile, final List<String> args) throws Exception {
        final File webStartJar = getOpenWebStartJar();
        launchExternal(jnlpFile, webStartJar, args);
    }

    private RuntimeInfo getLocalJavaRuntimeOrExit(final JNLPFile jnlpFile) {
        final Optional<RuntimeInfo> javaRuntime = getJavaRuntime(jnlpFile);
        if (!javaRuntime.isPresent()) {
            final String requestedVersions = describeRequestedVersions(getRequestedJres(jnlpFile));
            final Exception e = new IllegalStateException("could not find any suitable runtime for requested Java version " + requestedVersions);
            LOG.error("No suitable JVM found for requested Java version {}", requestedVersions);
            DialogFactory.showErrorDialog(Translator.getInstance().translate("jvmManager.error.noRuntimeFound", requestedVersions), e);
            return JNLPRuntime.exit(-1);
        }
        return javaRuntime.get();
    }

    /**
     * @return the Java versions requested by the JREs (as used for the lookup), e.g. {@code "1.8*, 11+ (32 bit)"}
     */
    static String describeRequestedVersions(final List<JREDesc> jres) {
        return jres.stream()
                .map(jre -> JvmVersionUtils.fromJnlp(jre.getVersion()) + (jre.isRequire32Bit() ? " (32 bit)" : ""))
                .distinct()
                .collect(Collectors.joining(", "));
    }

    private List<JREDesc> getRequestedJres(final JNLPFile jnlpFile) {
        final List<JREDesc> jres = new ArrayList<>(asList(jnlpFile.getResources().getJREs()));
        if (jres.isEmpty()) {
            jres.add(getDefaultJRE());
        }
        return jres;
    }

    Optional<RuntimeInfo> getJavaRuntime(final JNLPFile jnlpFile) {
        Assert.requireNonNull(jnlpFile, "jnlpFile");
        final List<JREDesc> jres = getRequestedJres(jnlpFile);
        for (JREDesc jre : jres) {
            final VersionString version = JvmVersionUtils.fromJnlp(jre.getVersion());
            final Vendor vendor = Vendor.fromStringOrAny(jre.getVendor());
            final boolean require32bit = jre.isRequire32Bit();
            try {
                final Optional<LocalJavaRuntime> javaRuntime = javaRuntimeProvider.getJavaRuntime(version, vendor, jre.getLocation(), require32bit);
                if (javaRuntime.isPresent()) {
                    LOG.debug("Found JVM {}", javaRuntime.get());
                    return javaRuntime.map(r -> new RuntimeInfo(r, jre));
                }
            } catch (final Exception e) {
                final String msg = Translator.getInstance().translate("jvmManager.error.downloadWithDetails", version, jre.getLocation());
                LOG.warn(msg, e);
                Notifications.showError(msg);
            }
        }

        if (RuntimeManagerConfig.isSearchOnPathAndJavaHome()) {
            // last resort: the JREs are checked in the order of the JNLP file, the first one matched by a system JVM wins
            LOG.debug("No suitable runtime found for the JREs requested in the JNLP file, checking system JVMs (PATH and JAVA_HOME)");
            for (JREDesc jre : jres) {
                final VersionString version = JvmVersionUtils.fromJnlp(jre.getVersion());
                final Vendor vendor = Vendor.fromStringOrAny(jre.getVendor());
                final Optional<LocalJavaRuntime> javaRuntime = javaRuntimeProvider.getSystemJavaRuntime(version, vendor, jre.isRequire32Bit());
                if (javaRuntime.isPresent()) {
                    LOG.info("Using system JVM {} since no other suitable runtime was found", javaRuntime.get());
                    return javaRuntime.map(r -> new RuntimeInfo(r, jre));
                }
            }
        }

        return Optional.empty();
    }

    private JREDesc getDefaultJRE() {
        try {
            return new JREDesc(VersionString.fromString("1.8+"), null, false, null, null, null, null, null);
        } catch (ParseException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * @param jnlpFile    the JNLPFile defining the application to launch
     * @param webstartJar the openwebstart.jar included in OWS
     * @param javawsArgs  the arguments to pass to javaws (aka IcedTea-Web)
     */
    private void launchExternal(
            final JNLPFile jnlpFile,
            final File webstartJar,
            final List<String> javawsArgs
    ) throws Exception {
        final RuntimeInfo runtimeInfo = getLocalJavaRuntimeOrExit(jnlpFile);
        ensureLaunchWithoutSandboxPermittedOrExit(jnlpFile, runtimeInfo.runtime.getVersion());
        LOG.info("using java runtime at '{}' for launching managed application", runtimeInfo.runtime.getJavaHome());
        final LocalJavaRuntime javaRuntime = runtimeInfo.runtime;
        final List<String> vmArgs = new ArrayList<>();
        final String localDeploymentPropertiesFilePath = System.getProperty(DeploymentConfiguration.LOCAL_DEPLOYMENT_PROPERTIES_FILE_PATH);
        if (localDeploymentPropertiesFilePath != null) {
            Install4JUtils.executableName().ifPresent(exeName ->
                getOwsExecutablePath(exeName).ifPresent(path -> vmArgs.add(propertyString(ITW_BIN_LOCATION, path))));
            vmArgs.add(propertyString(DeploymentConfiguration.LOCAL_DEPLOYMENT_PROPERTIES_FILE_PATH, localDeploymentPropertiesFilePath));
        } else {
            getOwsExecutablePath(JAVAWS).ifPresent(path -> vmArgs.add(propertyString(ITW_BIN_LOCATION, path)));
        }
        vmArgs.addAll(runtimeInfo.jreDesc.getAllVmArgs()); // java-vm-args in jnlp
        vmArgs.addAll(extractVmArgs(jnlpFile)); // <property name=".." value=".."/> in jnlp

        final String currJnlpFile = jnlpFile.getFileLocation().getFile();
        final String currJnlpFileName = currJnlpFile.substring(currJnlpFile.lastIndexOf('/') + 1);
        final List<String> vmArgsFromDeploymentProp = getVMargsFromDeploymentProp(currJnlpFileName); // jnlp specific VM args from deployment.properties
        if (vmArgsFromDeploymentProp.size() > 0) {
            vmArgs.addAll(vmArgsFromDeploymentProp);
        }
        vmArgs.addAll(vmArgumentsFromEnv());
        // to allow https connection to tunnel through proxy with auth
        // https://www.oracle.com/java/technologies/javase/8u111-relnotes.html
        // https://stackoverflow.com/questions/41806422/java-web-start-unable-to-tunnel-through-proxy-since-java-8-update-111
        vmArgs.add("-Djdk.http.auth.tunneling.disabledSchemes=");

        final String pathToJavaBinary = JavaExecutableFinder.findJavaExecutable(javaRuntime.getJavaHome());
        final VersionId version = javaRuntime.getVersion();

        LocalRuntimeManager.touch(javaRuntime);

        String blackListedJnlpProperties = getPropertyNames(vmArgsFromDeploymentProp);

        if (JAVA_1_8.contains(version)) {
            checkForJava9Arg(vmArgs);
            launchExternal(pathToJavaBinary, webstartJar.getPath(), vmArgs, javawsArgs, blackListedJnlpProperties);
        } else if (JAVA_9_OR_GREATER.contains(version)) {
            List<String> mergedVMArgs = JvmUtils.mergeJavaModulesVMArgs(vmArgs);
            if (JAVA_18_OR_GREATER.contains(version) && !JAVA_24_OR_GREATER.contains(version) ) {
                mergedVMArgs.add("-Djava.security.manager=allow");
            }
            launchExternal(pathToJavaBinary, webstartJar.getPath(), mergedVMArgs, javawsArgs, blackListedJnlpProperties);
        } else {
            throw new RuntimeException("Java " + version + " is not supported");
        }
    }

    /**
     * Since Java 24 there is no SecurityManager anymore (JEP 486), hence a JNLP application cannot be run
     * in a sandbox. Applications which would need a sandbox (i.e. those not requesting all-permissions)
     * are only launched with Java 24+ if the user explicitly accepted to run them without sandbox
     * ({@link ConfigurationConstants#KEY_NOSANDBOX} or -java24nosandbox) or disabled security
     * ({@link ConfigurationConstants#KEY_NOSECURITY} or -nosecurity). Otherwise, a dialog explains this
     * to the user and stage 1 exits without launching stage 2.
     */
    private void ensureLaunchWithoutSandboxPermittedOrExit(final JNLPFile jnlpFile, final VersionId javaVersion) {
        final ApplicationPermissionLevel permissionLevel = jnlpFile.getSecurity().getApplicationPermissionLevel();
        final boolean noSandbox = JNLPRuntime.isNoSandbox();
        final boolean securityDisabledByUser = JNLPRuntime.isSecurityDisabledByUser();
        if (isLaunchPermitted(javaVersion, permissionLevel, noSandbox, securityDisabledByUser)) {
            if (JAVA_24_OR_GREATER.contains(javaVersion)) {
                LOG.warn("Launching application with Java {} which has no SecurityManager (JEP 486). Requested permission level: {}, "
                                + "noSandbox (-java24nosandbox / {}) = {}, nosecurity (-nosecurity / {}) = {}",
                        javaVersion, permissionLevel, ConfigurationConstants.KEY_NOSANDBOX, noSandbox,
                        ConfigurationConstants.KEY_NOSECURITY, securityDisabledByUser);
            }
            return;
        }

        final String deploymentPropertiesFile = getUserDeploymentPropertiesFilePath();
        LOG.error("Refusing to launch application with Java {}: there is no SecurityManager (JEP 486), the application does not request all-permissions, " +
                        "{} is not set to true in {}, and neither {} nor {} was specified", javaVersion, ConfigurationConstants.KEY_NOSANDBOX,
                deploymentPropertiesFile, CommandLineOptions.JAVA24NOSANDBOX.getOption(), CommandLineOptions.NOSEC.getOption());
        if (!JNLPRuntime.isHeadless()) {
            DialogFactory.showNoSandboxNotPermittedDialog(javaVersion.toString(), ConfigurationConstants.KEY_NOSANDBOX,
                    deploymentPropertiesFile, CommandLineOptions.JAVA24NOSANDBOX.getOption());
        }
        JNLPRuntime.exit(-1);
    }

    /**
     * @param javaVersion            version of the JVM which would be used for stage 2
     * @param permissionLevel        the permission level requested in the JNLP file (may be null)
     * @param noSandbox              whether running without sandbox was accepted ({@link ConfigurationConstants#KEY_NOSANDBOX}
     *                               or -java24nosandbox), see {@link JNLPRuntime#isNoSandbox()}
     * @param securityDisabledByUser whether security was disabled ({@link ConfigurationConstants#KEY_NOSECURITY}
     *                               or -nosecurity), see {@link JNLPRuntime#isSecurityDisabledByUser()}
     * @return true if the application may be launched with the given JVM
     */
    static boolean isLaunchPermitted(final VersionId javaVersion, final ApplicationPermissionLevel permissionLevel,
                                     final boolean noSandbox, final boolean securityDisabledByUser) {
        if (!JAVA_24_OR_GREATER.contains(javaVersion)) {
            return true; // SecurityManager available, the sandbox is enforced, noSandbox is ignored
        }
        if (permissionLevel == ApplicationPermissionLevel.ALL) {
            // no sandbox requested; stage 2 refuses to grant all-permissions to jars which are not signed
            return true;
        }
        // as with older Java versions, disabling security means that no sandbox is used
        return noSandbox || securityDisabledByUser;
    }

    private static String getUserDeploymentPropertiesFilePath() {
        final String localDeploymentPropertiesFilePath = System.getProperty(DeploymentConfiguration.LOCAL_DEPLOYMENT_PROPERTIES_FILE_PATH);
        if (localDeploymentPropertiesFilePath != null) {
            return localDeploymentPropertiesFilePath;
        }
        return PathsAndFiles.USER_DEPLOYMENT_FILE.getFullPath();
    }

    private static String getPropertyNames(List<String> vmArgsFromDeploymentProp) {
        return vmArgsFromDeploymentProp.stream()
                .filter(k -> k.startsWith("-D"))
                .filter(k -> k.contains("="))
                .map(k -> k.substring(2))
                .map(k -> k.substring(0, k.indexOf('=')))
                .collect(Collectors.joining(ApplicationInstance.BLACKLISTED_PROPERTIES_SEPARATOR));
    }

    private List<String> vmArgumentsFromEnv() {
        final String args = System.getenv(JAVAWS_VM_ARGS);
        if (StringUtils.isBlank(args)) {
            return Collections.emptyList();
        }
        LOG.info("Found {} to append: {}", JAVAWS_VM_ARGS, args);

        try {
            JvmUtils.checkVMArgs(args);
            return JvmUtils.parseArguments(args);
        } catch (Exception e) {
            LOG.warn("Ignoring {} due to illegal Property {}", JAVAWS_VM_ARGS, e.getMessage());
            return Collections.emptyList();
        }
    }

    private List<String> getVMargsFromDeploymentProp(String currJnlpFileName) {
        final String depPropVMArgs = JNLPRuntime.getConfiguration().getProperty(JVMARGS_FOR_CURRENT_JNLPFILE + currJnlpFileName);
        LOG.debug("For {} found, specific vm args {}", currJnlpFileName, depPropVMArgs);
        if (depPropVMArgs != null) {
            try {
                return JvmUtils.parseArguments(depPropVMArgs);
            } catch (Exception e) {
                LOG.debug("For {}, error while parsing vmargs {}", currJnlpFileName, e.getMessage());
                return Collections.emptyList();
            }
        }
        return Collections.emptyList();
    }

    private void checkForJava9Arg(final List<String> javawsArgs) {
        final String result = javawsArgs.stream()
                .filter(JvmUtils::isValidStartingJavaModulesArgument)
                .collect(Collectors.joining(" "));
        if (result.length() > 0) {
            throw new IllegalArgumentException("Can not specify Java9 JVM args with JVM v1.8 : " + result);
        }
    }

    /**
     * Extracts properties specified as <property name=".." value=".."/> from the specified JNLP file.
     * This method checks the security permissions of the JNLP file,
     * and if the permission level is set to {@code ApplicationPermissionLevel.ALL},
     * it retrieves and processes the properties as JVM arguments, e.g. -Dproperty=value.
     * Only valid secure properties are included in the resulting list.
     * The properties that are not secure are set as System properties in Stage 2 by ApplicationInstance.setSystemPropertiesFromJnlp()
     *
     * @param jnlpFile the {@link JNLPFile} from which <property name=".." value=".."/> for JVM arguments are extracted.
     * @return a list of JVM arguments as {@link String}, or an empty list if the application
     *         permission level is not {@code ApplicationPermissionLevel.ALL}.
     */
    private List<String> extractVmArgs(final JNLPFile jnlpFile) {
        if (jnlpFile.getSecurity().getApplicationPermissionLevel() == ApplicationPermissionLevel.ALL) {
            final List<String> result = new ArrayList<>();
            final Map<String, String> properties = jnlpFile.getResources().getPropertiesMap();
            properties.keySet().forEach(key -> {
                if (JvmUtils.isValidSecureProperty(key)) {
                    result.add(propertyString(key, properties.get(key)));
                    LOG.debug("Set -D jvm arg for property {} from JNLP file properties map.", key);
                }
            });
            return result;
        }
        return Collections.emptyList();
    }

    private void launchExternal(
            final String pathToJavaBinary,
            final String pathToJar,
            final List<String> vmArgs,
            final List<String> javawsArgs,
            final String blackListedJnlpProperties
    ) throws IOException {
        final List<String> commands = new LinkedList<>();

        commands.add(quoteIfRequired(pathToJavaBinary));
        commands.add(quoteIfRequired("-Xbootclasspath/a:" + pathToJar));
        commands.addAll(vmArgs);
        commands.addAll(getRemoteDebuggingArgs());
        commands.add(Boot.class.getName());
        commands.addAll(javawsArgs);

        LOG.info("About to launch process with command:\n{}", String.join(" ", commands));

        final ProcessBuilder pb = new ProcessBuilder();
        final Map<String, String> env = pb.environment();
        env.put(ICEDTEA_WEB_SPLASH, NO_SPLASH);
        env.put(LOG_PREFIX_ENV, getLogFileNamePrefix());
        env.put(LOG_POSTFIX_ENV, "ows-stage2");
        env.put(ApplicationInstance.BLACKLIST_FOR_JNLP_PROPERTIES, blackListedJnlpProperties);

        final Process p = pb
                .command(commands)
                .inheritIO()
                .start();

        ProcessUtils.waitForSafely(p);
    }

    private Optional<String> getOwsExecutablePath(final String exeName) {
        final List<Optional<String>> possibleExeDirs = asList(
                Optional.ofNullable(System.getProperty(INSTALL_4_J_EXE_DIR)),
                Optional.ofNullable(System.getProperty(INSTALL_4_J_APP_DIR)),
                Install4JUtils.installationDirectory()
        );

        return possibleExeDirs.stream()
                .filter(Optional::isPresent)
                .map(Optional::get)
                .filter(dir -> containsJavawsExe(dir, exeName))
                .findFirst()
                .map(path -> Paths.get(path, exeName).toAbsolutePath().toString());
    }

    private boolean containsJavawsExe(String dir, String exeName) {
        try {
            final Path unixPath = Paths.get(dir, exeName);
            if (Files.isExecutable(unixPath)) {
                return true;
            }

            final Path windowsPath = Paths.get(dir, exeName + ".exe");
            if (Files.isExecutable(windowsPath)) {
                return true;
            }
        } catch (Exception ignored) {
            // do not log this
        }
        return false;
    }

    public static File getOpenWebStartJar() {
        final String classPath = System.getProperty("java.class.path");
        final String pathSeparator = System.getProperty("path.separator");
        final String javaHome = System.getProperty("java.home");
        final String[] classpathElements = classPath.split(Pattern.quote(pathSeparator));

        final List<File> jarCandidates = Arrays.stream(classpathElements)
                .filter((e) -> e.endsWith("openwebstart.jar"))
                .filter((e) -> !e.startsWith(javaHome))
                .map(File::new)
                .filter(File::exists)
                .map(File::getAbsoluteFile)
                .map(OwsJvmLauncher::canonicalFile)
                .collect(Collectors.toList());

        if (jarCandidates.size() == 1) {
            return jarCandidates.get(0);
        } else if (jarCandidates.size() > 1) {
            throw new IllegalStateException("multiple openwebstart jars found in classpath");
        } else {
            throw new IllegalStateException("openwebstart jar not found in classpath");
        }
    }

    private static File canonicalFile(File file) {
        try {
            return file.getCanonicalFile();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private List<String> getRemoteDebuggingArgs() {
        try {
            final DeploymentConfiguration configuration = JNLPRuntime.getConfiguration();
            final String debugActive = configuration.getProperty(OwsDefaultsProvider.REMOTE_DEBUG);
            if (Boolean.parseBoolean(debugActive)) {

                final String randomPortString = configuration.getProperty(OwsDefaultsProvider.RANDOM_DEBUG_PORT);
                final boolean usingAnyPort = Boolean.parseBoolean(randomPortString);

                final String startSuspendedString = configuration.getProperty(OwsDefaultsProvider.START_SUSPENDED);
                final boolean startSuspended = Boolean.parseBoolean(startSuspendedString);

                final String debugHost = configuration.getProperty(OwsDefaultsProvider.REMOTE_DEBUG_HOST);

                final String debugPort = configuration.getProperty(OwsDefaultsProvider.REMOTE_DEBUG_PORT);
                final int port = Integer.parseInt(debugPort);

                LOG.debug("Using Debug Host:" + usingAnyPort);
                LOG.debug("Using any port:" + usingAnyPort);
                LOG.debug("Start suspended:" + startSuspended);
                if (!usingAnyPort) {
                    // print only when relevant
                    LOG.debug("debug port " + port);
                }

                return Collections.singletonList(getRemoteDebugParameters(usingAnyPort, startSuspended, debugHost, port));
            }
        } catch (Exception e) {
            LOG.error("Failed in adding remote logging args.", e);
        }

        return Collections.emptyList();
    }

    private String propertyString(String key, String value) {
        return String.format("-D%s=%s", key, value);
    }

    private static class RuntimeInfo {
        private final LocalJavaRuntime runtime;
        private final JREDesc jreDesc;

        private RuntimeInfo(final LocalJavaRuntime runtime, final JREDesc jreDesc) {
            this.runtime = runtime;
            this.jreDesc = jreDesc;
        }
    }
}
