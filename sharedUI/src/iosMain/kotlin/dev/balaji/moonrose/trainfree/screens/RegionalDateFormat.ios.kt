package dev.balaji.moonrose.trainfree.screens

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.dateWithTimeIntervalSince1970

internal actual fun formatRegionalMediumDate(epochMillis: Long): String {
    val date = NSDate.dateWithTimeIntervalSince1970(epochMillis.toDouble() / 1000.0)
    return NSDateFormatter.localizedStringFromDate(
        date = date,
        dateStyle = NSDateFormatterMediumStyle,
        timeStyle = NSDateFormatterNoStyle,
    )
}
