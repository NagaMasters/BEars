import org.objectweb.asm.*;
import java.io.*;
import java.util.zip.*;

/**
 * Prepara sherpa-onnx per BWAListen "leggero":
 *  - toglie dall'AAR le librerie native (si scaricano a richiesta);
 *  - sostituisce ogni System.loadLibrary(...) delle classi con it.riccardo.listen.NativeLoader.load(...).
 * Uso: java -cp asm.jar:. PatchAar originale.aar leggero.aar
 */
public class PatchAar {
    public static void main(String[] a) throws Exception {
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(a[0]));
             ZipOutputStream out = new ZipOutputStream(new FileOutputStream(a[1]))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                String n = e.getName();
                if (n.startsWith("jni/")) { continue; }
                byte[] data = in.readAllBytes();
                if (n.equals("classes.jar")) data = patchJar(data);
                out.putNextEntry(new ZipEntry(n));
                out.write(data);
                out.closeEntry();
            }
        }
    }

    static byte[] patchJar(byte[] jar) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int patched = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar));
             ZipOutputStream out = new ZipOutputStream(bo)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                byte[] data = in.readAllBytes();
                if (e.getName().endsWith(".class")) {
                    final boolean[] hit = {false};
                    ClassReader cr = new ClassReader(data);
                    ClassWriter cw = new ClassWriter(0);
                    cr.accept(new ClassVisitor(Opcodes.ASM9, cw) {
                        public MethodVisitor visitMethod(int acc, String name, String desc, String sig, String[] ex) {
                            return new MethodVisitor(Opcodes.ASM9, super.visitMethod(acc, name, desc, sig, ex)) {
                                public void visitMethodInsn(int op, String owner, String n, String d, boolean itf) {
                                    if (op == Opcodes.INVOKESTATIC && owner.equals("java/lang/System")
                                            && n.equals("loadLibrary") && d.equals("(Ljava/lang/String;)V")) {
                                        hit[0] = true;
                                        super.visitMethodInsn(op, "it/riccardo/listen/NativeLoader", "load", d, false);
                                    } else super.visitMethodInsn(op, owner, n, d, itf);
                                }
                            };
                        }
                    }, 0);
                    if (hit[0]) { data = cw.toByteArray(); patched++; }
                }
                out.putNextEntry(new ZipEntry(e.getName()));
                out.write(data);
                out.closeEntry();
            }
        }
        if (patched == 0) throw new IllegalStateException("nessuna chiamata a loadLibrary trovata");
        System.err.println("classi modificate: " + patched);
        return bo.toByteArray();
    }
}
