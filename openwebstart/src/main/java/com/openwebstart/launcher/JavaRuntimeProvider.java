package com.openwebstart.launcher;

import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;

import java.net.URL;
import java.util.Optional;

public interface JavaRuntimeProvider {
    Optional<LocalJavaRuntime> getJavaRuntime(VersionString version, Vendor vendor, URL url, boolean require32bit);

    /**
     * Last resort lookup which is used if {@link #getJavaRuntime(VersionString, Vendor, URL, boolean)} did not
     * provide a runtime for any of the JREs requested in the JNLP file: checks whether the JVM found on the
     * {@code PATH} or, if that one does not match, the JVM referenced by the {@code JAVA_HOME} environment variable
     * satisfies the given requirements.
     * Only done if enabled by {@code ows.jvm.manager.searchOnPathAndJavaHome=true}.
     *
     * @return the JVM from {@code PATH} or {@code JAVA_HOME} if it matches the requirements, otherwise empty
     */
    default Optional<LocalJavaRuntime> getSystemJavaRuntime(VersionString version, Vendor vendor, boolean require32bit) {
        return Optional.empty();
    }
}
