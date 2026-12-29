package org.photocleaner.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * How much of the library the system is letting this app see.
 *
 * Android 14 made "Select photos" a normal answer to the storage permission: the app then holds
 * READ_MEDIA_VISUAL_USER_SELECTED instead of READ_MEDIA_IMAGES and can only read the pictures the
 * user picked. Reading that state as "no permission" (or not reading it at all) is what made the
 * app scan a handful of photos and report them as the whole library.
 */
enum class Access { NONE, PARTIAL, FULL }

object Perms {

    const val VISUAL_USER_SELECTED = "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"

    private fun granted(ctx: Context, p: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun images(ctx: Context): Access {
        if (Build.VERSION.SDK_INT >= 33 && granted(ctx, Manifest.permission.READ_MEDIA_IMAGES)) return Access.FULL
        if (Build.VERSION.SDK_INT >= 34 && granted(ctx, VISUAL_USER_SELECTED)) return Access.PARTIAL
        if (Build.VERSION.SDK_INT < 33 && granted(ctx, Manifest.permission.READ_EXTERNAL_STORAGE)) return Access.FULL
        return Access.NONE
    }

    fun videos(ctx: Context): Access {
        if (Build.VERSION.SDK_INT >= 33 && granted(ctx, Manifest.permission.READ_MEDIA_VIDEO)) return Access.FULL
        if (Build.VERSION.SDK_INT >= 34 && granted(ctx, VISUAL_USER_SELECTED)) return Access.PARTIAL
        if (Build.VERSION.SDK_INT < 33 && granted(ctx, Manifest.permission.READ_EXTERNAL_STORAGE)) return Access.FULL
        return Access.NONE
    }

    /** The set to ask for. On 14+ it includes the partial-access permission, so the answer is readable. */
    fun requested(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            VISUAL_USER_SELECTED
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /**
     * The way out when the system has stopped showing the dialog: after two denials Android
     * answers "denied" without asking again, and the only place left is the app's settings page.
     */
    fun settingsIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
