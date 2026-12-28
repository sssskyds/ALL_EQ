package com.example.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.drawable.toBitmap
import java.text.Collator

data class InstalledApp(val packageName: String, val label: String)

/** The apps that have an icon on the home screen. Reading them takes a moment, so do not call this on the main thread. */
object InstalledApps {
    fun list(context: Context): List<InstalledApp> {
        val manager = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) manager.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0))
        else manager.queryIntentActivities(launcher, 0)
        val alphabet = Collator.getInstance()
        return found.map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
            .map { InstalledApp(it.packageName, manager.getApplicationLabel(it).toString()) }
            .sortedWith { a, b -> alphabet.compare(a.label, b.label) }
    }

    fun icon(context: Context, packageName: String, size: Int): Bitmap? =
        runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(size, size) }.getOrNull()
}
