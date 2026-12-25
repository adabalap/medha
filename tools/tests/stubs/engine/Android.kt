package android.content
class ApplicationInfo { @JvmField var nativeLibraryDir: String = "/lib" }
open class Context { val cacheDir = java.io.File("/tmp"); val applicationInfo = ApplicationInfo() }
