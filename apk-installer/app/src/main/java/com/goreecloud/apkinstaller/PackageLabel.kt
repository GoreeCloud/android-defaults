package com.goreecloud.apkinstaller

/**
 * An APK label is untrusted presentation metadata, not identity or publisher proof.
 * Bound the amount of text inspected, discard direction/format controls and collapse
 * whitespace. Keep the separately parsed package ID visible in the inspection UI.
 */
internal fun safePackageLabel(raw: CharSequence?, packageName: String): String {
    if (raw == null) return packageName
    val result = StringBuilder()
    var at = 0
    var count = 0
    var space = false
    while (at < raw.length && at < 512 && count < 120) {
        val cp = Character.codePointAt(raw, at)
        at += Character.charCount(cp)
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
            space = result.isNotEmpty()
            continue
        }
        if (Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT.toInt() ||
            Character.getType(cp) == Character.SURROGATE.toInt()) continue
        if (space && count < 119) {
            result.append(' ')
            count++
        }
        space = false
        result.appendCodePoint(cp)
        count++
    }
    return result.toString().ifBlank { packageName }
}
