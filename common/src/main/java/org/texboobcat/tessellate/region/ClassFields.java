package org.texboobcat.tessellate.region;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;
import javax.annotation.Nullable;

/**
 * The field names a class declares in its class file as shipped, before any mixin adds fields.
 * The class loader serves a class file as a resource untransformed, so comparing it with the
 * loaded class tells which fields a mod added (review-mt22 R3).
 */
final class ClassFields {

    private ClassFields() {
    }

    /** Null when the class file cannot be read or parsed. */
    @Nullable
    static Set<String> declaredInClassFile(Class<?> type) {
        ClassLoader loader = type.getClassLoader();
        if (loader == null) {
            return null;
        }
        String resource = type.getName().replace('.', '/') + ".class";
        try (InputStream in = loader.getResourceAsStream(resource)) {
            return in == null ? null : fieldNames(in);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // A minimal reader of the class file format: the constant pool, then the field table.
    static Set<String> fieldNames(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(raw);
        if (in.readInt() != 0xCAFEBABE) {
            throw new IOException("not a class file");
        }
        in.readUnsignedShort();
        in.readUnsignedShort();
        String[] utf8 = readConstantPool(in);
        in.readUnsignedShort(); // access flags
        in.readUnsignedShort(); // this class
        in.readUnsignedShort(); // super class
        in.skipNBytes(2L * in.readUnsignedShort()); // interfaces
        int fields = in.readUnsignedShort();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < fields; i++) {
            in.readUnsignedShort(); // access flags
            names.add(utf8[in.readUnsignedShort()]);
            in.readUnsignedShort(); // descriptor
            skipAttributes(in);
        }
        return names;
    }

    private static String[] readConstantPool(DataInputStream in) throws IOException {
        int count = in.readUnsignedShort();
        String[] utf8 = new String[count];
        for (int i = 1; i < count; i++) {
            int tag = in.readUnsignedByte();
            if (tag == 1) {
                utf8[i] = in.readUTF();
            } else {
                in.skipNBytes(constantSize(tag));
                if (tag == 5 || tag == 6) {
                    i++; // long and double take two entries
                }
            }
        }
        return utf8;
    }

    // Bytes after the tag for each constant kind (JVMS 4.4); 0 marks an unknown tag.
    private static final int[] CONSTANT_SIZE = new int[21];

    static {
        for (int tag : new int[] {7, 8, 16, 19, 20}) {
            CONSTANT_SIZE[tag] = 2;
        }
        CONSTANT_SIZE[15] = 3;
        for (int tag : new int[] {3, 4, 9, 10, 11, 12, 17, 18}) {
            CONSTANT_SIZE[tag] = 4;
        }
        CONSTANT_SIZE[5] = 8;
        CONSTANT_SIZE[6] = 8;
    }

    private static long constantSize(int tag) throws IOException {
        int size = tag < CONSTANT_SIZE.length ? CONSTANT_SIZE[tag] : 0;
        if (size == 0) {
            throw new IOException("unknown constant tag " + tag);
        }
        return size;
    }

    private static void skipAttributes(DataInputStream in) throws IOException {
        int attributes = in.readUnsignedShort();
        for (int i = 0; i < attributes; i++) {
            in.readUnsignedShort();
            in.skipNBytes(in.readInt() & 0xFFFFFFFFL);
        }
    }
}
