package com.openwebstart.launcher;

import com.openwebstart.config.OwsDefaultsProvider;
import com.openwebstart.jvm.RuntimeManagerConfig;
import com.openwebstart.jvm.os.OperationSystem;
import com.openwebstart.jvm.runtimes.LocalJavaRuntime;
import com.openwebstart.jvm.runtimes.Vendor;
import net.adoptopenjdk.icedteaweb.StringUtils;
import net.adoptopenjdk.icedteaweb.jnlp.element.resource.JREDesc;
import net.adoptopenjdk.icedteaweb.jnlp.element.security.ApplicationPermissionLevel;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionId;
import net.adoptopenjdk.icedteaweb.jnlp.version.VersionString;
import net.sourceforge.jnlp.JNLPFile;
import net.sourceforge.jnlp.JNLPFileFactory;
import net.sourceforge.jnlp.config.DeploymentConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Paths;
import java.text.MessageFormat;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.ResourceBundle;
import java.util.stream.Stream;

class OwsJvmLauncherTest {

    private final LocalJavaRuntime runtimeDummy = new LocalJavaRuntime("1.2.3", OperationSystem.WIN64, "Karakun", Paths.get("some/dummy/path"), LocalDateTime.now(), true, true);

    @BeforeEach
    void init() {
        RuntimeManagerConfig.setConfiguration(new DeploymentConfiguration());
        RuntimeManagerConfig.setSearchOnPathAndJavaHome(true);
    }

    @AfterEach
    void reset() {
        RuntimeManagerConfig.setConfiguration(null);
    }

    @ParameterizedTest
    @MethodSource("testData")
    public void testJreInformationExtraction(final String jnlpFileName, final String expectedVersion, final String expectedVendor, final String expectedUrl) throws Exception {
        //given
        final URL jnlpUrl = OwsJvmLauncherTest.class.getResource(jnlpFileName);
        final JNLPFile file = new JNLPFileFactory().create(jnlpUrl);

        final VersionString expectedRuntimeVersion = VersionString.fromString(expectedVersion);
        final Vendor expectedRuntimeVendor = Vendor.fromStringOrAny(expectedVendor);
        final URL expectedRuntimeUrl = Optional.ofNullable(expectedUrl)
                .filter(u -> !StringUtils.isBlank(u))
                .map(u -> toURL(u))
                .orElse(null);

        final JavaRuntimeProvider provider = (version, vendor, url, require32bit) -> {
            Assertions.assertEquals(expectedRuntimeVersion, version);
            Assertions.assertEquals(expectedRuntimeVendor, vendor);
            Assertions.assertEquals(expectedRuntimeUrl, url);
            Assertions.assertEquals(false, require32bit);
            return Optional.of(runtimeDummy);
        };

        final OwsJvmLauncher launcher = new OwsJvmLauncher(provider);

        //when
        launcher.getJavaRuntime(file);

        //no 'than' part since the assertations happens in the dummy JavaRuntimeProvider
    }

    @Test
    public void testSystemJvmIsUsedAsLastResort() throws Exception {
        //given
        final JNLPFile file = new JNLPFileFactory().create(OwsJvmLauncherTest.class.getResource("jnlp-8.jnlp"));
        final List<String> calls = new ArrayList<>();
        final JavaRuntimeProvider provider = new JavaRuntimeProvider() {
            @Override
            public Optional<LocalJavaRuntime> getJavaRuntime(VersionString version, Vendor vendor, URL url, boolean require32bit) {
                calls.add("regular " + version);
                return Optional.empty();
            }

            @Override
            public Optional<LocalJavaRuntime> getSystemJavaRuntime(VersionString version, Vendor vendor, boolean require32bit) {
                calls.add("system " + version);
                return Optional.of(runtimeDummy);
            }
        };

        //when
        final Optional<?> runtime = new OwsJvmLauncher(provider).getJavaRuntime(file);

        //than
        Assertions.assertTrue(runtime.isPresent());
        // all JREs are looked up regularly before the system JVM is considered, the first JRE matched by a system JVM wins
        Assertions.assertEquals(Arrays.asList("regular 17+", "regular 11*", "system 17+"), calls);
    }

    @Test
    public void testSystemJvmIsCheckedForJresInJnlpOrder() throws Exception {
        //given
        final JNLPFile file = new JNLPFileFactory().create(OwsJvmLauncherTest.class.getResource("jnlp-8.jnlp"));
        final List<String> calls = new ArrayList<>();
        final JavaRuntimeProvider provider = new JavaRuntimeProvider() {
            @Override
            public Optional<LocalJavaRuntime> getJavaRuntime(VersionString version, Vendor vendor, URL url, boolean require32bit) {
                return Optional.empty();
            }

            @Override
            public Optional<LocalJavaRuntime> getSystemJavaRuntime(VersionString version, Vendor vendor, boolean require32bit) {
                calls.add("system " + version);
                return version.equals(VersionString.fromString("11*")) ? Optional.of(runtimeDummy) : Optional.empty();
            }
        };

        //when
        final Optional<?> runtime = new OwsJvmLauncher(provider).getJavaRuntime(file);

        //than
        Assertions.assertTrue(runtime.isPresent());
        Assertions.assertEquals(Arrays.asList("system 17+", "system 11*"), calls);
    }

    @Test
    public void testSystemJvmIsNotCheckedIfLaterJreHasRuntime() throws Exception {
        //given
        final JNLPFile file = new JNLPFileFactory().create(OwsJvmLauncherTest.class.getResource("jnlp-8.jnlp"));
        final JavaRuntimeProvider provider = new JavaRuntimeProvider() {
            @Override
            public Optional<LocalJavaRuntime> getJavaRuntime(VersionString version, Vendor vendor, URL url, boolean require32bit) {
                // only the second JRE has a regular runtime
                return version.equals(VersionString.fromString("11*")) ? Optional.of(runtimeDummy) : Optional.empty();
            }

            @Override
            public Optional<LocalJavaRuntime> getSystemJavaRuntime(VersionString version, Vendor vendor, boolean require32bit) {
                return Assertions.fail("the system JVM must not be checked if a regular runtime was found for any JRE");
            }
        };

        //when
        final Optional<?> runtime = new OwsJvmLauncher(provider).getJavaRuntime(file);

        //than
        Assertions.assertTrue(runtime.isPresent());
    }

    @Test
    public void testSystemJvmIsNotCheckedIfDisabled() throws Exception {
        //given
        RuntimeManagerConfig.setSearchOnPathAndJavaHome(false);
        final JNLPFile file = new JNLPFileFactory().create(OwsJvmLauncherTest.class.getResource("jnlp-8.jnlp"));
        final JavaRuntimeProvider provider = new JavaRuntimeProvider() {
            @Override
            public Optional<LocalJavaRuntime> getJavaRuntime(VersionString version, Vendor vendor, URL url, boolean require32bit) {
                return Optional.empty();
            }

            @Override
            public Optional<LocalJavaRuntime> getSystemJavaRuntime(VersionString version, Vendor vendor, boolean require32bit) {
                return Assertions.fail("the system JVM must not be checked if " + OwsDefaultsProvider.SEARCH_JVM_ON_PATH_AND_JAVA_HOME + " is disabled");
            }
        };

        //when
        final Optional<?> runtime = new OwsJvmLauncher(provider).getJavaRuntime(file);

        //than
        Assertions.assertFalse(runtime.isPresent());
    }

    @Test
    public void testNoRuntimeIfSystemJvmDoesNotMatch() throws Exception {
        //given
        final JNLPFile file = new JNLPFileFactory().create(OwsJvmLauncherTest.class.getResource("jnlp-8.jnlp"));
        final JavaRuntimeProvider provider = (version, vendor, url, require32bit) -> Optional.empty();

        //when
        final Optional<?> runtime = new OwsJvmLauncher(provider).getJavaRuntime(file);

        //than
        Assertions.assertFalse(runtime.isPresent());
    }

    @Test
    public void testDescribeRequestedVersions() throws Exception {
        //given
        final List<JREDesc> jres = Arrays.asList(
                new JREDesc(VersionString.fromString("8"), null, false, null, null, null, null, null),
                new JREDesc(VersionString.fromString("11+"), "Karakun", true, null, null, null, null, null),
                new JREDesc(VersionString.fromString("11+"), null, true, null, null, null, null, null));

        //when
        final String description = OwsJvmLauncher.describeRequestedVersions(jres);

        //than
        Assertions.assertEquals("8*, 11+ (32 bit)", description);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "de", "es", "fr", "pt"})
    public void testNoRuntimeFoundMessageContainsRequestedVersion(final String language) {
        //given
        final ResourceBundle bundle = ResourceBundle.getBundle("i18n", Locale.forLanguageTag(language),
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));

        //when
        final String message = MessageFormat.format(bundle.getString("jvmManager.error.noRuntimeFound"), "1.8*, 11+");

        //than
        Assertions.assertTrue(message.endsWith("1.8*, 11+"), message);
        Assertions.assertFalse(message.contains("{0}"), message);
    }

    private static Stream<Arguments> testData() {
        return Stream.of(
                Arguments.of("jnlp-1.jnlp", "1.8+", "*", null),
                Arguments.of("jnlp-2.jnlp", "1.8*", "*", null),
                Arguments.of("jnlp-3.jnlp", "1.8*", "Karakun", null),
                Arguments.of("jnlp-4.jnlp", "1.8*", "*", null),
                Arguments.of("jnlp-5.jnlp", "1.8*", "*", null),
                Arguments.of("jnlp-6.jnlp", "1.8*", "*", null),
                Arguments.of("jnlp-7.jnlp", "1.8*", "AnyVendor", "http://www.any-vendor.net/jvm"));
    }

    @ParameterizedTest
    @MethodSource("noSandboxTestData")
    public void testIsLaunchPermitted(final String javaVersion, final ApplicationPermissionLevel permissionLevel,
                                      final boolean noSandbox, final boolean noSecurity, final boolean expected) {
        Assertions.assertEquals(expected, OwsJvmLauncher.isLaunchPermitted(VersionId.fromString(javaVersion), permissionLevel, noSandbox, noSecurity));
    }

    private static Stream<Arguments> noSandboxTestData() {
        return Stream.of(
                // Java < 24: noSandbox and nosecurity are not needed
                Arguments.of("1.8.0_432", ApplicationPermissionLevel.NONE, false, false, true),
                Arguments.of("17.0.13", null, false, false, true),
                Arguments.of("23.0.1", ApplicationPermissionLevel.NONE, false, false, true),
                Arguments.of("23.0.1", ApplicationPermissionLevel.ALL, true, true, true),
                // Java 24+: all-permissions applications are exempted
                Arguments.of("24", ApplicationPermissionLevel.ALL, false, false, true),
                Arguments.of("25.0.1", ApplicationPermissionLevel.ALL, false, false, true),
                // Java 24+: sandbox applications need noSandbox or nosecurity
                Arguments.of("24", ApplicationPermissionLevel.NONE, false, false, false),
                Arguments.of("24.0.2", null, false, false, false),
                Arguments.of("25.0.1", ApplicationPermissionLevel.J2EE, false, false, false),
                Arguments.of("24.0.2", ApplicationPermissionLevel.NONE, true, false, true),
                Arguments.of("25.0.1", null, true, false, true),
                Arguments.of("24", ApplicationPermissionLevel.NONE, false, true, true),
                Arguments.of("25.0.1", ApplicationPermissionLevel.J2EE, false, true, true),
                Arguments.of("25.0.1", null, true, true, true));
    }

    private static URL toURL(final String urlString) {
        try {
            return new URL(urlString);
        } catch (MalformedURLException e) {
            throw new RuntimeException("Can not create URL: " + urlString, e);
        }
    }

}
