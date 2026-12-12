package com.goreecloud.apkinstaller

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

/** Only the package from a completed, correlated Android installation result. */
internal fun completedPackageForLaunch(state: ScreenState): String? =
    state.subject?.packageName?.takeIf {
        !state.active && !state.busy && !state.pending &&
            state.preview == null && state.archive == null &&
            state.message == "Android reported successful installation."
    }

/** Resolve only this package's platform-provided front-door activity. */
internal fun installedAppLaunchIntent(context: Context, packageName: String): Intent? =
    try {
        context.packageManager.getLaunchIntentForPackage(packageName)?.takeIf {
            it.component?.packageName == packageName
        }
    } catch (_: SecurityException) {
        null
    }

/** Resolve again on explicit click; the package may have changed since rendering. */
internal fun openCompletedApp(activity: Activity, expectedPackage: String): Boolean {
    if (activity.isFinishing || activity.isDestroyed ||
        completedPackageForLaunch(InstallController.state.value) != expectedPackage) return false
    val intent = installedAppLaunchIntent(activity, expectedPackage) ?: return false
    return try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
