package io.github.pierrebog.lasermediaplayer.testing

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

/** What the app's stores ask of a context: folders, under [root], and
 * preferences, kept in memory. */
class FakeContext(private val root: File) : ContextWrapper(null) {

    private val preferences = HashMap<String, SharedPreferences>()

    override fun getApplicationContext(): Context = this
    override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
    override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        preferences.getOrPut(name) { fakePreferences() }
}

/** The interface's language, as the options set it: every test that depends
 * on it says which it is. */
fun setInterfaceLanguage(tag: String) =
    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))

/* Preferences in memory, by the methods' names: get..., put... */
private fun fakePreferences(): SharedPreferences {
    val values = HashMap<Any, Any>()

    fun editor(): SharedPreferences.Editor {
        val changes = ArrayList<() -> Unit>()
        return proxy(SharedPreferences.Editor::class.java) { self, name, args ->
            when (name) {
                "commit", "apply" -> {
                    changes.forEach { it() }
                    changes.clear()
                    if (name == "commit") true else null
                }
                "clear" -> self.also { changes += { values.clear() } }
                "remove" -> self.also { changes += { values.remove(args[0]) } }
                else -> self.also {
                    changes += { args[1]?.let { values[args[0]!!] = it } ?: values.remove(args[0]) }
                }
            }
        }
    }

    return proxy(SharedPreferences::class.java) { _, name, args ->
        when (name) {
            "edit" -> editor()
            "contains" -> args[0] in values
            "getAll" -> HashMap(values)
            else -> if (name.startsWith("get")) values[args[0]] ?: args[1] else null
        }
    }
}

private fun <T : Any> proxy(type: Class<T>, call: (self: Any, name: String, args: Array<out Any?>) -> Any?): T {
    val handler = InvocationHandler { self, method, args ->
        call(self, method.name, args ?: emptyArray<Any?>())
    }
    return type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf<Class<*>>(type), handler))!!
}
