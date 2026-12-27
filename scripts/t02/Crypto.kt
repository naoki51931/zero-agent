package androidx.security.crypto
import android.content.Context
class MasterKey {
    enum class KeyScheme { AES256_GCM }
    class Builder(c: Context) {
        fun setKeyScheme(s: KeyScheme) = this
        fun build() = MasterKey()
    }
}
object EncryptedSharedPreferences {
    enum class PrefKeyEncryptionScheme { AES256_SIV }
    enum class PrefValueEncryptionScheme { AES256_GCM }
    fun create(c: Context,n:String,k:MasterKey,a:PrefKeyEncryptionScheme,b:PrefValueEncryptionScheme) = Memory(c)
}
class Memory(val c: Context) {
    fun getString(k:String,f:String) = c.data[k] ?: f
    fun edit() = this
    fun putString(k:String,v:String):Memory { c.data[k]=v; return this }
    fun apply() {}
    fun commit() = true
}
