package com.raijin.app.python

import android.content.Context
import android.util.Log

/**
 * Reflection-safe bridge to Chaquopy (MIT, offline on-device Python).
 *
 * Chaquopy is opt-in (`-Praijin.enablePython=true`) so default APK builds stay
 * fast and small (~15-25 MB lighter). When enabled, this bridge initializes the
 * embedded Python runtime lazily on first use and exposes `raijin_tools.py`.
 */
object PythonBridge {
    private const val TAG = "PythonBridge"

    fun isAvailable(): Boolean = runCatching {
        Class.forName("com.chaquo.python.Python")
        true
    }.getOrDefault(false)

    fun ensureStarted(context: Context): Boolean {
        if (!isAvailable()) return false
        return runCatching {
            val pyCls = Class.forName("com.chaquo.python.Python")
            val isStarted = pyCls.getMethod("isStarted").invoke(null) as Boolean
            if (!isStarted) {
                val androidPlatformCls = Class.forName("com.chaquo.python.android.AndroidPlatform")
                val platform = androidPlatformCls.getConstructor(Context::class.java).newInstance(context.applicationContext)
                val platformInterface = Class.forName("com.chaquo.python.Python\$Platform")
                pyCls.getMethod("start", platformInterface).invoke(null, platform)
            }
            true
        }.onFailure { Log.w(TAG, "Chaquopy init failed: ${it.message}") }.getOrDefault(false)
    }

    fun callModuleFunction(context: Context, moduleName: String, fnName: String, vararg args: Any?): String? {
        if (!ensureStarted(context)) return null
        return runCatching {
            val pyCls = Class.forName("com.chaquo.python.Python")
            val py = pyCls.getMethod("getInstance").invoke(null)
            val mod = py.javaClass.getMethod("getModule", String::class.java).invoke(py, moduleName)
            val res = mod.javaClass.getMethod("callAttr", String::class.java, Array<Any?>::class.java)
                .invoke(mod, fnName, args)
            res?.toString()
        }.onFailure { Log.w(TAG, "Python call $moduleName.$fnName failed: ${it.message}") }.getOrNull()
    }
}
