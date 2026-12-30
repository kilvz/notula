package id.notula.app.ui

import android.content.pm.PackageManager

/** Play distribution only lists packages visible through its launcher query. */
internal fun extraVisiblePackages(@Suppress("UNUSED_PARAMETER") pm: PackageManager): List<String> = emptyList()
