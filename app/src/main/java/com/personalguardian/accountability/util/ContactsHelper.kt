package com.personalguardian.accountability.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat

/**
 * Best-effort "find this person's number" lookup for the "call X" / "message
 * X" voice commands — reads ONLY the display name and phone number columns of
 * the contact you named, nothing else in your address book, and nothing is
 * ever read unless you ask Guardian to call or message someone by name.
 */
object ContactsHelper {

    data class Found(val displayName: String, val number: String)

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /** Returns the best name match's number, or null if contacts access isn't
     * granted or nothing matches — callers should fall back to asking for a
     * raw phone number in either case, never fail silently. */
    fun findNumber(context: Context, name: String): Found? {
        if (!hasPermission(context)) return null
        val needle = name.trim()
        if (needle.isBlank()) return null

        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$needle%")

        context.contentResolver.query(uri, projection, selection, args, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            // Prefer an exact (case-insensitive) name match over the first partial hit.
            var fallback: Found? = null
            while (cursor.moveToNext()) {
                val displayName = cursor.getString(nameIdx) ?: continue
                val number = cursor.getString(numberIdx) ?: continue
                val found = Found(displayName, number)
                if (displayName.equals(needle, ignoreCase = true)) return found
                if (fallback == null) fallback = found
            }
            return fallback
        }
        return null
    }
}
