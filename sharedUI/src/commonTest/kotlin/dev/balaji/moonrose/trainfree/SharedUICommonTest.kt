package dev.balaji.moonrose.trainfree

import dev.balaji.moonrose.trainfree.model.Profile
import dev.balaji.moonrose.trainfree.notifications.shouldPromptExactAlarmOnRestTimerStart
import dev.balaji.moonrose.trainfree.notifications.shouldShowProfileExactAlarmRow
import dev.balaji.moonrose.trainfree.screens.formatCountdown
import dev.balaji.moonrose.trainfree.screens.formatMonthDay
import dev.balaji.moonrose.trainfree.screens.formatMonthYear
import dev.balaji.moonrose.trainfree.screens.initialBmiInputs
import dev.balaji.moonrose.trainfree.screens.progressionYAxisBounds
import dev.balaji.moonrose.trainfree.screens.remainingSecondsUntil
import dev.balaji.moonrose.trainfree.screens.verticalLineCanvasX
import dev.balaji.moonrose.trainfree.screens.weeklyVisitBlockRects
import dev.balaji.moonrose.trainfree.screens.yAxisBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedUICommonTest {

    @Test
    fun formatCountdownFormatsMinutesAndPaddedSeconds() {
        assertEquals("2:00", formatCountdown(120L))
        assertEquals("1:05", formatCountdown(65L))
        assertEquals("0:09", formatCountdown(9L))
        assertEquals("0:00", formatCountdown(0L))
        assertEquals("0:00", formatCountdown(-5L))
    }

    @Test
    fun remainingSecondsUntilCeilsSubSecondRemainders() {
        val endsAt = 200_000L
        assertEquals(120L, remainingSecondsUntil(endsAtMillis = endsAt, nowMillis = 80_000L))
        assertEquals(120L, remainingSecondsUntil(endsAtMillis = endsAt, nowMillis = 80_001L))
        assertEquals(119L, remainingSecondsUntil(endsAtMillis = endsAt, nowMillis = 81_000L))
        assertEquals(1L, remainingSecondsUntil(endsAtMillis = endsAt, nowMillis = 199_999L))
        assertEquals(0L, remainingSecondsUntil(endsAtMillis = endsAt, nowMillis = 200_000L))
        assertEquals(0L, remainingSecondsUntil(endsAtMillis = endsAt, nowMillis = 205_000L))
    }

    @Test
    fun formatMonthDayAndYearUseDayPartsAndLocalizedMonths() {
        val nov14 = 20771L // 2026-11-14
        val may03 = 20211L // 2025-05-03
        assertEquals("Nov-14", formatMonthDay(nov14))
        assertEquals("Nov 26", formatMonthYear(nov14))

        val swedishMonths = listOf("Jan", "Feb", "Mar", "Apr", "Maj", "Jun", "Jul", "Aug", "Sep", "Okt", "Nov", "Dec")
        assertEquals("Maj-03", formatMonthDay(may03, swedishMonths))
        assertEquals("Maj 25", formatMonthYear(may03, swedishMonths))
    }

    @Test
    fun yAxisBoundsExpandsFlatAndNarrowSeriesToAtLeastTwoUnits() {
        assertEquals(99.0 to 101.0, yAxisBounds(100.0, 100.0))
        assertEquals(99.0 to 101.0, yAxisBounds(100.0, 101.0))
        val (lo, hi) = yAxisBounds(5.6, 7.2)
        assertTrue(lo <= 5.6 && hi >= 7.2 && hi - lo >= 2.0)
        assertEquals(80.0 to 120.0, yAxisBounds(80.0, 120.0))
    }

    @Test
    fun verticalLineCanvasXAlignsTargetXToGrid() {
        assertEquals(
            20f,
            verticalLineCanvasX(
                targetX = 100.0,
                minX = 100.0,
                xStep = 7.0,
                drawingStart = 20f,
                xSpacing = 40f,
                layoutDirectionMultiplier = 1,
            ),
        )
        assertEquals(
            100f,
            verticalLineCanvasX(
                targetX = 114.0,
                minX = 100.0,
                xStep = 7.0,
                drawingStart = 20f,
                xSpacing = 40f,
                layoutDirectionMultiplier = 1,
            ),
        )
        assertEquals(
            140f,
            verticalLineCanvasX(
                targetX = 121.0,
                minX = 100.0,
                xStep = 7.0,
                drawingStart = 20f,
                xSpacing = 40f,
                layoutDirectionMultiplier = 1,
            ),
        )
        assertEquals(
            120f,
            verticalLineCanvasX(
                targetX = 114.0,
                minX = 100.0,
                xStep = 7.0,
                drawingStart = 200f,
                xSpacing = 40f,
                layoutDirectionMultiplier = -1,
            ),
        )
        assertNull(
            verticalLineCanvasX(
                targetX = 114.0,
                minX = 100.0,
                xStep = 0.0,
                drawingStart = 20f,
                xSpacing = 40f,
                layoutDirectionMultiplier = 1,
            ),
        )
    }

    @Test
    fun progressionYAxisBoundsSupportsNegativePctChangeRanges() {
        assertEquals(-6.0 to -4.0, progressionYAxisBounds(-5.0, -5.0))
        val (lo, hi) = progressionYAxisBounds(-1.2, 0.3)
        assertTrue(lo <= -1.2 && hi >= 0.3 && hi - lo >= 2.0)
        assertEquals(-15.0 to 20.0, progressionYAxisBounds(-15.0, 20.0))
    }

    @Test
    fun initialBmiInputsReturnsInputsOnlyWhenWeightAndHeightArePositiveFinite() {
        val complete = Profile(id = 1L, age = 30, gender = null, weight = 99.0, height = 183.0)
        assertEquals(99.0 to 183.0, initialBmiInputs(complete))

        assertNull(initialBmiInputs(null))
        assertNull(initialBmiInputs(complete.copy(weight = null)))
        assertNull(initialBmiInputs(complete.copy(height = null)))
        assertNull(initialBmiInputs(complete.copy(weight = 0.0)))
        assertNull(initialBmiInputs(complete.copy(weight = -1.0)))
        assertNull(initialBmiInputs(complete.copy(weight = Double.NaN)))
        assertNull(initialBmiInputs(complete.copy(weight = Double.POSITIVE_INFINITY)))
        assertNull(initialBmiInputs(complete.copy(height = 0.0)))
        assertNull(initialBmiInputs(complete.copy(height = -1.0)))
        assertNull(initialBmiInputs(complete.copy(height = Double.NaN)))
        assertNull(initialBmiInputs(complete.copy(height = Double.POSITIVE_INFINITY)))
    }

    @Test
    fun shouldShowProfileExactAlarmRowRequiresNotificationsOnAndSettingSupported() {
        assertTrue(shouldShowProfileExactAlarmRow(notificationsEnabled = true, exactAlarmSettingSupported = true))
        assertFalse(shouldShowProfileExactAlarmRow(notificationsEnabled = false, exactAlarmSettingSupported = true))
        assertFalse(shouldShowProfileExactAlarmRow(notificationsEnabled = true, exactAlarmSettingSupported = false))
        assertFalse(shouldShowProfileExactAlarmRow(notificationsEnabled = false, exactAlarmSettingSupported = false))
    }

    @Test
    fun shouldPromptExactAlarmOnRestTimerStartRequiresAllConditions() {
        assertTrue(
            shouldPromptExactAlarmOnRestTimerStart(
                hasActiveRestTimer = true,
                notificationsEnabled = true,
                canScheduleExactAlarms = false,
                exactAlarmPrompted = false,
            ),
        )
        assertFalse(
            shouldPromptExactAlarmOnRestTimerStart(
                hasActiveRestTimer = false,
                notificationsEnabled = true,
                canScheduleExactAlarms = false,
                exactAlarmPrompted = false,
            ),
        )
        assertFalse(
            shouldPromptExactAlarmOnRestTimerStart(
                hasActiveRestTimer = true,
                notificationsEnabled = false,
                canScheduleExactAlarms = false,
                exactAlarmPrompted = false,
            ),
        )
        assertFalse(
            shouldPromptExactAlarmOnRestTimerStart(
                hasActiveRestTimer = true,
                notificationsEnabled = true,
                canScheduleExactAlarms = true,
                exactAlarmPrompted = false,
            ),
        )
        assertFalse(
            shouldPromptExactAlarmOnRestTimerStart(
                hasActiveRestTimer = true,
                notificationsEnabled = true,
                canScheduleExactAlarms = false,
                exactAlarmPrompted = true,
            ),
        )
    }

    @Test
    fun weeklyVisitBlockRectsStacksFromBottomAndPreservesEmptyWeeks() {
        val rects = weeklyVisitBlockRects(
            counts = listOf(3, 0, 2, 3),
            canvasWidth = 118f,
            canvasHeight = 40f,
            colGapPx = 6f,
            rowGapPx = 2f,
            maxSingleBarWidthPx = 24f,
        )
        assertEquals(8, rects.size)

        // Bar width = (118 - 6 * 3) / 4 = 25f; block height = (40 - 2 * 2) / 3 = 12f
        val col0 = rects.take(3)
        assertEquals(0f, col0[0].left, 0.01f)
        assertEquals(25f, col0[0].width, 0.01f)
        assertEquals(12f, col0[0].height, 0.01f)
        assertEquals(40f, col0[0].top + col0[0].height, 0.01f)
        assertEquals(col0[0].top - 2f, col0[1].top + col0[1].height, 0.01f)
        assertEquals(0f, col0[2].top, 0.01f)

        // Week 1 has 0 visits so it emits no rects, and week 2 starts at slot 2 (2 * 31f = 62f).
        val col2 = rects.drop(3).take(2)
        assertEquals(62f, col2[0].left, 0.01f)
        assertEquals(40f, col2[0].top + col2[0].height, 0.01f)
        assertEquals(col2[0].top - 2f, col2[1].top + col2[1].height, 0.01f)

        // Week 3 starts at slot 3 (3 * 31f = 93f).
        val col3 = rects.drop(5)
        assertEquals(93f, col3[0].left, 0.01f)
    }

    @Test
    fun weeklyVisitBlockRectsStaysCompactForLowCountsAndFitsHighCounts() {
        val singleWorkout = weeklyVisitBlockRects(
            counts = listOf(1),
            canvasWidth = 200f,
            canvasHeight = 40f,
            colGapPx = 6f,
            rowGapPx = 2.5f,
            maxSingleBarWidthPx = 24f,
        )
        assertEquals(1, singleWorkout.size)
        assertEquals(24f, singleWorkout[0].width, 0.01f)
        assertTrue(singleWorkout[0].height <= 40f / 3f + 0.01f)
        assertEquals(40f, singleWorkout[0].top + singleWorkout[0].height, 0.01f)

        val highCount = weeklyVisitBlockRects(
            counts = listOf(10, 2),
            canvasWidth = 100f,
            canvasHeight = 40f,
            colGapPx = 6f,
            rowGapPx = 2.5f,
            maxSingleBarWidthPx = 24f,
        )
        assertEquals(12, highCount.size)
        assertTrue(highCount.all { it.top >= -0.01f && it.height >= 1f })
        val firstCol = highCount.take(10)
        for (i in 1 until firstCol.size) {
            assertTrue(firstCol[i].top + firstCol[i].height < firstCol[i - 1].top)
        }
    }

    @Test
    fun weeklyVisitBlockRectsReturnsEmptyForEmptyOrAllZeroCounts() {
        assertTrue(weeklyVisitBlockRects(emptyList(), 100f, 40f, 6f, 2.5f, 24f).isEmpty())
        assertTrue(weeklyVisitBlockRects(listOf(0, 0, 0), 100f, 40f, 6f, 2.5f, 24f).isEmpty())
        assertTrue(weeklyVisitBlockRects(listOf(2, 3), 0f, 40f, 6f, 2.5f, 24f).isEmpty())
    }
}
