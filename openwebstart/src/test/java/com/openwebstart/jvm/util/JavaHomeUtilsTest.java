package com.openwebstart.jvm.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaHomeUtilsTest {

    @Test
    void isSameJvm(@TempDir Path tempDir) throws Exception {
        //given
        final Path jvm = Files.createDirectories(tempDir.resolve("jdk").resolve("bin")).getParent();
        final Path other = Files.createDirectories(tempDir.resolve("other"));

        //than
        assertTrue(JavaHomeUtils.isSameJvm(jvm, jvm.resolve("bin").resolve("..")));
        assertFalse(JavaHomeUtils.isSameJvm(jvm, other));
        assertFalse(JavaHomeUtils.isSameJvm(jvm, null));
        assertFalse(JavaHomeUtils.isSameJvm(null, jvm));
    }

    @Test
    void isSameJvm_comparesPathsIfTheyDoNotExist(@TempDir Path tempDir) {
        //given
        final Path missing = tempDir.resolve("missing");

        //than
        assertTrue(JavaHomeUtils.isSameJvm(missing, tempDir.resolve(".").resolve("missing")));
        assertFalse(JavaHomeUtils.isSameJvm(missing, tempDir.resolve("other")));
    }

    @Test
    void isInternalJvm(@TempDir Path tempDir) {
        // the tests run on a JVM, its java home is the "internal" one
        assertTrue(JavaHomeUtils.isInternalJvm(Paths.get(System.getProperty("java.home"))));
        assertFalse(JavaHomeUtils.isInternalJvm(tempDir));
        assertFalse(JavaHomeUtils.isInternalJvm(null));
    }
}
