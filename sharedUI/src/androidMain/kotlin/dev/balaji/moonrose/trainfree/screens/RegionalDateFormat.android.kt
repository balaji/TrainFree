package dev.balaji.moonrose.trainfree.screens

import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal actual fun formatRegionalMediumDate(epochMillis: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(Date(epochMillis))
