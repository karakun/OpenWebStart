package com.openwebstart.launcher;

import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;

import java.net.URL;
import java.util.Optional;

public interface JavaRuntimeProvider {

    /**
     * @return a JVM matching the requirements, otherwise empty: an active JVM known to OWS, a JVM downloaded from the
     * JVM server (depending on the update strategy) or a deactivated JVM the user agreed to use
     */
    Optional<LocalJavaRuntime> getJavaRuntime(VersionString version, Vendor vendor, URL url, boolean require32bit);

    /**
     * @return a JVM from {@code PATH} or {@code JAVA_HOME} matching the requirements, otherwise empty
     */
    default Optional<LocalJavaRuntime> getSystemJavaRuntime(VersionString version, Vendor vendor, boolean require32bit) {
        return Optional.empty();
    }
}
