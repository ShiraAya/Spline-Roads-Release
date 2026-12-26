import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.*;

/**
 * Mirror Forge's BlockEntitySupplier rule and the project access transformer on
 * the compiler classpath. No Minecraft classes from here enter the mod jar.
 */
class Access {
    private static final String BLOCK_ENTITY =
        "net/minecraft/world/level/block/entity/BlockEntityType";
    private static final Map<String, Set<String>> MEMBERS = Map.of(
        "Camera", Set.of("setPosition(Lnet/minecraft/world/phys/Vec3;)V"),
        "Font", Set.of("getFontSet(Lnet/minecraft/resources/ResourceLocation;)"
            + "Lnet/minecraft/client/gui/font/FontSet;"),
        "AbstractTexture", Set.of("mipmap", "blur"),
        "LocalPlayer", Set.of("autoJumpTime"),
        "LevelRenderer", Set.of("viewArea", "lastCameraChunkX", "lastCameraChunkY", "lastCameraChunkZ")
    );

    private static int makePublic(int flags) {
        return (flags & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
    }

    public static void main(String... args) throws Exception {
        try (var zip = new ZipFile("dev.jar");
             var out = new ZipOutputStream(Files.newOutputStream(Path.of("dev-at.jar")))) {
            for (var e : Collections.list(zip.entries())) {
                String path = e.getName();
                if (!path.startsWith("net/minecraft/") || !path.endsWith(".class")) continue;
                String type = path.substring(path.lastIndexOf('/') + 1, path.length() - 6);
                if (!MEMBERS.containsKey(type) && !path.startsWith(BLOCK_ENTITY)) continue;
                Set<String> members = MEMBERS.getOrDefault(type, Set.of());
                var reader = new ClassReader(zip.getInputStream(e));
                var writer = new ClassWriter(reader, 0);
                reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
                    @Override public void visitInnerClass(String name, String outer, String inner, int flags) {
                        int access = name.equals(BLOCK_ENTITY + "$BlockEntitySupplier") ? makePublic(flags) : flags;
                        super.visitInnerClass(name, outer, inner, access);
                    }

                    @Override public FieldVisitor visitField(int flags, String name, String desc,
                                                             String signature, Object value) {
                        int access = members.contains(name) ? makePublic(flags) : flags;
                        return super.visitField(access, name, desc, signature, value);
                    }

                    @Override public MethodVisitor visitMethod(int flags, String name, String desc,
                                                               String signature, String[] exceptions) {
                        int access = members.contains(name + desc) ? makePublic(flags) : flags;
                        return super.visitMethod(access, name, desc, signature, exceptions);
                    }
                }, 0);
                out.putNextEntry(new ZipEntry(path));
                out.write(writer.toByteArray());
                out.closeEntry();
            }
        }
    }
}
