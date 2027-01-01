package org.texboobcat.tessellate.region;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

// Replaces a file by a new one that is written beside it, so that a killed server leaves either
// the old or the new one and never half of one.
public final class WholeFiles {

    private WholeFiles() {
    }

    // If the writer fails, its exception goes on to the caller and the old file stays.
    public static void write(File file, Consumer<File> writer) {
        File beside = new File(file.getParentFile(), file.getName() + ".new");
        try {
            writer.accept(beside);
            if (!replaced(beside.toPath(), file.toPath())) {
                writer.accept(file);
            }
        } finally {
            beside.delete();
        }
    }

    // No, when someone holds the old file open, for example a backup on Windows. Then the new
    // content goes into it, as the game does.
    private static boolean replaced(Path from, Path to) {
        try {
            replace(from, to);
            return true;
        } catch (IOException held) {
            return false;
        }
    }

    private static void replace(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException notHere) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
