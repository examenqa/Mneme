package com.mneme.android

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes

internal enum class ShellDestination(
    @get:StringRes val title: Int,
    @get:StringRes val description: Int,
    @get:DrawableRes val icon: Int,
) {
    CAPTURE(R.string.capture, R.string.capture_empty, R.drawable.ic_capture),
    LIBRARY(R.string.library, R.string.library_empty, R.drawable.ic_library),
    RECALL(R.string.recall, R.string.recall_empty, R.drawable.ic_recall),
    SETTINGS(R.string.settings, R.string.settings_empty, R.drawable.ic_settings);

    // Top-level tabs share Capture as their Back destination. At Capture, Android handles Back.
    val backTarget: ShellDestination?
        get() = if (this == start) null else start

    companion object {
        val start = CAPTURE
    }
}
