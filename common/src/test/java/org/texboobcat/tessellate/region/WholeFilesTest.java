package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WholeFilesTest {

    @TempDir
    Path folder;

    private static Consumer<File> text(String text) {
        return file -> {
            try {
                Files.writeString(file.toPath(), text);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void throwAs(Throwable failure) throws T {
        throw (T) failure;
    }

    private long files() throws IOException {
        try (var list = Files.list(folder)) {
            return list.count();
        }
    }

    @Test
    void theNewFileTakesTheOldOnesPlace() throws Exception {
        Path file = folder.resolve("backpacks.dat");
        WholeFiles.write(file.toFile(), text("old"));
        assertEquals("old", Files.readString(file));
        // While the new one is being written, the old one is whole.
        WholeFiles.write(file.toFile(), beside -> {
            text("half").accept(beside);
            try {
                assertEquals("old", Files.readString(file));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
            text("new").accept(beside);
        });
        assertEquals("new", Files.readString(file));
        assertEquals(1, files());
    }

    @Test
    void aFailedWriteLeavesTheOldFile() throws Exception {
        Path file = folder.resolve("backpacks.dat");
        WholeFiles.write(file.toFile(), text("old"));
        // The game's writer throws an IOException without saying so.
        assertThrows(IOException.class, () -> WholeFiles.write(file.toFile(), beside -> {
            text("half").accept(beside);
            WholeFilesTest.<RuntimeException>throwAs(new IOException("disk full"));
        }));
        assertEquals("old", Files.readString(file));
        assertEquals(1, files());
    }
}
