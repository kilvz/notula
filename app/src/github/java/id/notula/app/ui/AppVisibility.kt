package id.notula.app.ui

import android.content.Intent
import android.content.pm.PackageManager

/** GitHub distribution explicitly allows broader package discovery. */
internal fun extraVisiblePackages(pm: PackageManager): List<String> {
    val fromMain = runCatching {
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN), 0).map { it.activityInfo.packageName }
    }.getOrDefault(emptyList())
    val fromInstalled = runCatching {
        pm.getInstalledApplications(PackageManager.GET_META_DATA).map { it.packageName }
    }.getOrDefault(emptyList())
    return (fromMain + fromInstalled).distinct()
}
