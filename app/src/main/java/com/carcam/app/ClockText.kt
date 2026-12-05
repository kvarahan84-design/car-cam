package com.carcam.app

import java.text.SimpleDateFormat
import java.util.Locale

/** A date format whose morning and afternoon read "am" and "pm", as in 10:49 pm. */
fun clockFormat(pattern: String, locale: Locale = Locale.US) = SimpleDateFormat(pattern, locale).apply {
    dateFormatSymbols = dateFormatSymbols.apply { amPmStrings = arrayOf("am", "pm") }
}

const val TIME = "h:mm a"
