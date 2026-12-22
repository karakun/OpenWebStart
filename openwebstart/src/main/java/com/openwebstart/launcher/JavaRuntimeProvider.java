package com.openwebstart.launcher;

import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;

import java.net.URL;
import java.util.Optional;

public interface JavaRuntimeProvider {

    /**
     * @return a JVM known to OWS matching the requirements, otherwise empty
     */
    Optional<LocalJavaRuntime> getJavaRuntime(VersionString version, Vendor vendor, URL url, boolean require32bit);

    /**
     * @return a JVM from {@code PATH} or {@code JAVA_HOME} matching the requirements, otherwise empty
     */
    default Optional<LocalJavaRuntime> getSystemJavaRuntime(VersionString version, Vendor vendor, boolean require32bit) {
        return Optional.empty();
    }
}
