package com.goreecloud.apkinstaller

/** Test-only diagnostic labels; never an authorization to dismiss a window. */
internal object FocusDiagnostics {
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
        // Avoid host-JVM versus Android ICU regex grammar differences entirely.
        val valueLine = line.trim()
        val prefix = "mCurrentFocus=Window{"
        if (!valueLine.startsWith(prefix) || !valueLine.endsWith("}")) return "unavailable"
        val body = valueLine.substring(prefix.length, valueLine.length - 1)
        val first = body.indexOf(' ')
        if (first !in 1..32 || body.take(first).any { it !in "0123456789abcdefABCDEF" })
            return "unavailable"
        val second = body.indexOf(' ', first + 1)
        if (second <= first + 2 || second - first > 12 || body[first + 1] != 'u' ||
            body.substring(first + 2, second).any { it !in '0'..'9' }) return "unavailable"
        val name = body.substring(second + 1)
        if (name.isEmpty() || name.any { it == '}' || it == '\r' || it == '\n' })
            return "unavailable"
        return title(name)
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
