package com.goreecloud.apkinstaller

/** Test-only diagnostic labels; never an authorization to dismiss a window. */
internal object FocusDiagnostics {
    private val focus = Regex("""^\s*mCurrentFocus=Window\{[0-9a-fA-F]+ u[0-9]+ ([^}\r\n]+)}\s*$""")
    private val known = mapOf(
        "NotificationShade" to "notification-shade", "StatusBar" to "status-bar",
        "Keyguard" to "keyguard", "Application Not Responding" to "anr",
        "Application Error" to "app-error", "AppErrorDialog" to "app-error",
        "AppNotRespondingDialog" to "anr"
    )
    fun title(value: String?): String = when {
        value == null -> "unavailable"
        value.length > 160 -> "redacted"
        value in known -> known.getValue(value)
        value == "com.goreecloud.apkinstaller/.MainActivity" ||
            value == "com.goreecloud.apkinstaller/com.goreecloud.apkinstaller.MainActivity" -> "installer"
        else -> "unknown"
    }
    fun dump(value: String?): String {
        if (value == null || value.length > 524288) return "unavailable"
        val matches = value.lineSequence().filter { it.trimStart().startsWith("mCurrentFocus=") }.take(2).toList()
        if (matches.size > 1) return "ambiguous"
        val line = matches.singleOrNull() ?: return "unavailable"
        if (line.trim() == "mCurrentFocus=null") return "none"
        return title(focus.matchEntire(line)?.groupValues?.get(1))
    }
    fun label(value: String?): String? = when (value) {
        "Wait" -> "wait"
        "Close app" -> "close-app"
        "App info" -> "app-info"
        "System UI isn't responding", "System UI isn’t responding" -> "system-ui-anr"
        "System UI keeps stopping" -> "system-ui-crash"
        "Google Play services keeps stopping" -> "play-services-crash"
        "OK" -> "ok"
        "Cancel" -> "cancel"
        else -> null
    }
}
