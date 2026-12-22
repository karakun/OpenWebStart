package com.openwebstart.jvm.util;

import net.adoptopenjdk.icedteaweb.os.OsUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class JavaExecutableFinderTest {

    private static final String OS_SPECIFIC_JAVA = OsUtil.isWindows() ? "java.exe" : "java";

    @Test
    void findJavaExecutable_inBinOfJavaHome(@TempDir Path javaHome) throws Exception {
        //given
        final Path java = createExecutable(Files.createDirectories(javaHome.resolve("bin")).resolve(OS_SPECIFIC_JAVA));

        //when
        final String found = JavaExecutableFinder.findJavaExecutable(javaHome);

        //than
        assertEquals(java.toAbsolutePath().normalize().toString(), found);
    }

    @Test
    void findJavaExecutable_throwsWithoutJavaExecutable(@TempDir Path javaHome) throws Exception {
        assertThrows(IllegalStateException.class, () -> JavaExecutableFinder.findJavaExecutable(javaHome));

        Files.createDirectories(javaHome.resolve("bin"));
        assertThrows(IllegalStateException.class, () -> JavaExecutableFinder.findJavaExecutable(javaHome));
    }

    @Test
    void findJavaExecutableInFolder_found(@TempDir Path folder) throws Exception {
        //given
        final Path java = createExecutable(folder.resolve(OS_SPECIFIC_JAVA));

        //when
        final Optional<Path> found = JavaExecutableFinder.findJavaExecutableInFolder(folder);

        //than
        assertEquals(Optional.of(java.toAbsolutePath().normalize()), found);
    }

    @Test
    void findJavaExecutableInFolder_prefersExecutableOfCurrentOs(@TempDir Path folder) throws Exception {
        //given
        createExecutable(folder.resolve("java"));
        createExecutable(folder.resolve("java.exe"));

        //when
        final Optional<Path> found = JavaExecutableFinder.findJavaExecutableInFolder(folder);

        //than
        assertEquals(Optional.of(folder.resolve(OS_SPECIFIC_JAVA).toAbsolutePath().normalize()), found);
    }

    @Test
    void findJavaExecutableInFolder_emptyIfNotFound(@TempDir Path folder) throws Exception {
        assertFalse(JavaExecutableFinder.findJavaExecutableInFolder(folder).isPresent());
        assertFalse(JavaExecutableFinder.findJavaExecutableInFolder(folder.resolve("missing")).isPresent());

        // a folder named like the executable is not an executable
        Files.createDirectories(folder.resolve("other").resolve(OS_SPECIFIC_JAVA));
        assertFalse(JavaExecutableFinder.findJavaExecutableInFolder(folder.resolve("other")).isPresent());
    }

    @Test
    void findJavaExecutableInFolder_ignoresNonExecutableFile(@TempDir Path folder) throws Exception {
        assumeFalse(OsUtil.isWindows());
        //given
        Files.createFile(folder.resolve("java"));

        //than
        assertFalse(JavaExecutableFinder.findJavaExecutableInFolder(folder).isPresent());
    }

    @Test
    void findJavaExecutableInFolder_folderIsSymbolicLink(@TempDir Path tempDir) throws Exception {
        assumeFalse(OsUtil.isWindows());
        //given
        // like /bin -> /usr/bin on many Linux distributions
        final Path realBin = Files.createDirectories(tempDir.resolve("usr").resolve("bin"));
        createExecutable(realBin.resolve("java"));
        final Path linkedBin = Files.createSymbolicLink(tempDir.resolve("bin"), realBin);

        //when
        final Optional<Path> found = JavaExecutableFinder.findJavaExecutableInFolder(linkedBin);

        //than
        assertEquals(Optional.of(linkedBin.resolve("java").toAbsolutePath().normalize()), found);
    }

    private static Path createExecutable(final Path file) throws Exception {
        Files.createFile(file);
        if (!file.toFile().setExecutable(true)) {
            throw new IllegalStateException("cannot make " + file + " executable");
        }
        return file;
    }
}
