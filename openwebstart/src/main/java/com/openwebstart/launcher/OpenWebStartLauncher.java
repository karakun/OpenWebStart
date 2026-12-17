package com.openwebstart.launcher;

import com.install4j.api.launcher.StartupNotification;
import com.install4j.runtime.installer.helper.InstallerUtil;
import com.openwebstart.install4j.Install4JUtils;
import com.openwebstart.proxy.windows.WindowsProxyUtils;
import net.adoptopenjdk.icedteaweb.JavaSystemProperties;
import net.adoptopenjdk.icedteaweb.logging.Logger;
import net.adoptopenjdk.icedteaweb.logging.LoggerFactory;
import net.sourceforge.jnlp.util.logging.FileLog;

import java.net.ProxySelector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static com.openwebstart.util.PathQuoteUtil.quoteIfRequired;


/**
 * This launcher resolves OS specific command line argument handling and starts Iced-Tea Web with the correct
 * argument arrangement.
 */
public class OpenWebStartLauncher {

    static {
        // this is placed here above the anything else to ensure no logger has been created prior to this line
        FileLog.setLogFileNamePrefix(FileLog.FILE_LOG_NAME_FORMATTER.format(new Date()));
        FileLog.setLogFileNamePostfix("ows-init");
    }

    private static final Logger LOG = LoggerFactory.getLogger(OpenWebStartLauncher.class);

    /**
     * System properties set by the install4j launcher which the install4j runtime uses to find the
     * installation directory. They must be passed on to the phase two JVM started on macOS.
     */
    private static final List<String> INSTALL4J_LAUNCHER_PROPERTIES = Arrays.asList(
            "install4j.launcherId",
            "exe4j.moduleName",
            "install4j.runtimeDir"
    );

    static {
        if (InstallerUtil.isWindows()) {
            // Use system proxy in case access to windows registry is blocked
            System.setProperty("java.net.useSystemProxies", "true");
            WindowsProxyUtils.windowsDefaultProxySelector = ProxySelector.getDefault();
        }
    }

    public static void main(String... args) {
        final List<String> arguments = new ArrayList<>(Arrays.asList(args));
        if (!InstallerUtil.isMacOS()) {
            LOG.info("Starting OWS from dir {} with main args {}.", Install4JUtils.installationDirectory(), arguments);
            PhaseTwoWebStartLauncher.main(arguments.toArray(new String[0]));
        } else {
            Install4JUtils.applicationVersion().ifPresent(v -> LOG.info("Starting OpenWebStart MacLauncher {}", v));

            StartupNotification.registerStartupListener(parameters -> {
                try {
                    LOG.info("MacOS detected, Launcher needs to add JNLP file name {} to the list of arguments.", parameters);
                    arguments.add(parameters); // add file name at the end
                    LOG.info("OWS main args {}.", arguments);

                    final List<String> commands = new ArrayList<>();
                    commands.add(quoteIfRequired(JavaSystemProperties.getJavaHome() + "/bin/java"));
                    commands.add("-Dapple.awt.UIElement=true");
                    // Pass on the install4j launcher properties so that the install4j runtime in the child JVM
                    // can locate the installation's .install4j directory (i4jparams.conf, installer variables).
                    // Without them it falls back to the temp native lib dir / current working directory.
                    INSTALL4J_LAUNCHER_PROPERTIES.forEach(name -> {
                        final String value = System.getProperty(name);
                        if (value != null && !value.isEmpty()) {
                            commands.add("-D" + name + "=" + value);
                        }
                    });
                    commands.add("-cp");
                    commands.add(JavaSystemProperties.getJavaClassPath());
                    commands.add(PhaseTwoWebStartLauncher.class.getName());
                    commands.addAll(arguments);

                    LOG.info("Starting: " + commands);
                    new ProcessBuilder().command(commands).inheritIO().start();
                } catch (Exception e) {
                    LOG.error("Error in starting JNLP application", e);
                    throw new RuntimeException("Error in starting JNLP application", e);
                }
            });
        }
    }
}
