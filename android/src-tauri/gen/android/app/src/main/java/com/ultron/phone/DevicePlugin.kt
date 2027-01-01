package com.ultron.phone

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import app.tauri.annotation.Command
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin

/**
 * What this phone is: memory, storage, cores, Android version, chip and screen, read once by
 * frontend/src/lib/device.ts. Its tier (S to D) picks Gemma's max tokens, whether Gemma is
 * offered at all, and the camera and Pilot defaults. Nothing here leaves the phone.
 */
@TauriPlugin
class DevicePlugin(private val activity: Activity) : Plugin(activity) {
    @Command
    fun profile(invoke: Invoke) {
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val out = JSObject()
        out.put("ramBytes", mi.totalMem.toDouble())
        out.put("lowRam", am.isLowRamDevice)
        out.put("freeBytes", activity.getExternalFilesDir(null)?.usableSpace?.toDouble() ?: 0.0)
        out.put("cores", Runtime.getRuntime().availableProcessors())
        out.put("sdk", Build.VERSION.SDK_INT)
        out.put("soc", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE)
        val dm = activity.resources.displayMetrics
        out.put("screenW", dm.widthPixels)
        out.put("screenH", dm.heightPixels)
        out.put("dpi", dm.densityDpi)
        invoke.resolve(out)
    }
}
