package com.openwebstart.jvm;

import com.openwebstart.config.OwsDefaultsProvider;
import net.sourceforge.jnlp.config.DeploymentConfiguration;
import net.sourceforge.jnlp.config.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.openwebstart.config.OwsDefaultsProvider.SEARCH_JVM_ON_PATH_AND_JAVA_HOME;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeManagerConfigTest {

    @BeforeEach
    void init() {
        RuntimeManagerConfig.setConfiguration(new DeploymentConfiguration());
    }

    @AfterEach
    void reset() {
        RuntimeManagerConfig.setConfiguration(null);
    }

    @Test
    void testChangeOfNonDefaultServerAllowedSetting() {
        final boolean initialValue = RuntimeManagerConfig.isNonDefaultServerAllowed();
        RuntimeManagerConfig.setNonDefaultServerAllowed(!initialValue);
        final boolean newValue = RuntimeManagerConfig.isNonDefaultServerAllowed();
        Assertions.assertNotEquals(newValue, initialValue);
    }

    @Test
    void searchOnPathAndJavaHomeIsDisabledByDefault() {
        //when
        final Setting setting = new OwsDefaultsProvider().getDefaults().stream()
                .filter(s -> SEARCH_JVM_ON_PATH_AND_JAVA_HOME.equals(s.getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(SEARCH_JVM_ON_PATH_AND_JAVA_HOME + " has no default"));

        //than
        assertEquals("ows.jvm.manager.searchOnPathAndJavaHome", setting.getName());
        assertEquals("false", setting.getDefaultValue());
        assertDoesNotThrow(() -> setting.getValidator().validate("true"));
        assertThrows(IllegalArgumentException.class, () -> setting.getValidator().validate("yes"));
    }

    @Test
    void searchOnPathAndJavaHomeCanBeEnabled() {
        //given
        assertFalse(RuntimeManagerConfig.isSearchOnPathAndJavaHome());

        //when
        RuntimeManagerConfig.setSearchOnPathAndJavaHome(true);

        //than
        assertTrue(RuntimeManagerConfig.isSearchOnPathAndJavaHome());
    }
}
