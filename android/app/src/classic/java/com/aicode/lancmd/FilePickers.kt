package com.aicode.lancmd

import android.content.Context
import java.util.Calendar

internal fun Context.pickFileDate(current: Calendar, select: (Calendar) -> Unit) {
    android.app.DatePickerDialog(
        this,
        { _, year, month, day ->
            current.set(year, month, day)
            select(current)
        },
        current.get(Calendar.YEAR),
        current.get(Calendar.MONTH),
        current.get(Calendar.DAY_OF_MONTH)
    ).apply {
        datePicker.minDate = FILE_TIME_RANGE.first
        datePicker.maxDate = FILE_TIME_RANGE.last
    }.show()
}

internal fun Context.pickFileTime(current: Calendar, select: (Calendar) -> Unit) {
    android.app.TimePickerDialog(
        this,
        { _, hour, minute ->
            current.set(Calendar.HOUR_OF_DAY, hour)
            current.set(Calendar.MINUTE, minute)
            select(current)
        },
        current.get(Calendar.HOUR_OF_DAY),
        current.get(Calendar.MINUTE),
        android.text.format.DateFormat.is24HourFormat(this)
    ).show()
}
