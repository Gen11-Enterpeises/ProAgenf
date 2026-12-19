package com.personalguardian.accountability.data

import androidx.room.TypeConverter

class Converters {
    @TypeConverter
    fun fromGrantSource(value: GrantSource): String = value.name

    @TypeConverter
    fun toGrantSource(value: String): GrantSource = GrantSource.valueOf(value)
}
