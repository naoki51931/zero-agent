package android.content

import java.io.File
import java.io.OutputStream

// Standalone JVM probe only. No Android source set includes these doubles.
class ContentValues {
    fun put(key: String, value: String) = Unit
}

class Context(val filesDir: File, val contentResolver: Resolver)

class Resolver(val open: () -> OutputStream?) {
    fun insert(collection: String, values: ContentValues) = "synthetic"
    fun openOutputStream(uri: String, mode: String): OutputStream? {
        check(mode == "wt")
        return open()
    }
}
