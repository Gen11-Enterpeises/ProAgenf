package com.personalguardian.accountability.util

import com.personalguardian.accountability.security.SecureKeyStore
import java.time.LocalTime

/** Fixed daily study hours during which the chosen apps stay shut. */
object StudyBlock {

    /** Minutes since midnight. A window may cross midnight; start == end is empty. */
    fun inWindow(now: Int, start: Int, end: Int): Boolean =
        if (start <= end) now >= start && now < end else now >= start || now < end

    fun blocks(keyStore: SecureKeyStore, packageName: String): Boolean {
        if (!keyStore.studyBlockEnabled || packageName in Constants.ALWAYS_ALLOWED_PACKAGES) return false
        if (packageName !in keyStore.studyBlockApps) return false
        val time = LocalTime.now()
        return inWindow(time.hour * 60 + time.minute, keyStore.studyBlockStart, keyStore.studyBlockEnd)
    }

    fun format(minutes: Int): String = LocalTime.of(minutes / 60, minutes % 60)
        .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
}
