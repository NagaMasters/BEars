package it.riccardo.listen

import java.io.File

/**
 * Le classi di sherpa-onnx (modificate in fase di build) chiamano questo al posto di
 * System.loadLibrary: il motore nativo non è nell'APK ma si scarica dentro l'app.
 */
object NativeLoader {
    @Volatile var dir: File? = null

    @JvmStatic
    fun load(name: String) {
        val folder = dir
        val file = folder?.let { File(it, "lib$name.so") }
        if (folder != null && file != null && file.exists()) {
            // onnxruntime per prima: il ponte JNI ne ha bisogno
            File(folder, "libonnxruntime.so").takeIf { it.exists() }?.let { System.load(it.absolutePath) }
            System.load(file.absolutePath)
        } else {
            System.loadLibrary(name)
        }
    }
}
