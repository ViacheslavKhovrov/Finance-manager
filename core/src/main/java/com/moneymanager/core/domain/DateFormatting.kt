package com.moneymanager.core.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

data class DateRange(
    val startDate: LocalDate,
    val endDate: LocalDate,
) {
    val startIsoUtc: String get() = DateFormatting.startOfDayUtcIso(startDate)
    val endIsoUtcExclusive: String get() = DateFormatting.startOfDayUtcIso(endDate.plusDays(1))
    val totalDays: Long get() = ChronoUnit.DAYS.between(startDate, endDate) + 1L
}

object DateFormatting {
    private val isoUtcFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
        .withZone(ZoneOffset.UTC)
    private val localDateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun nowUtcIso(): String = isoUtcFormatter.format(Instant.now())

    fun formatInstantUtc(instant: Instant): String = isoUtcFormatter.format(instant)

    fun parseUtcIso(iso: String): Instant {
        return runCatching { Instant.parse(iso) }.getOrElse {
            val normalized = if (iso.length == 10) "${iso}T00:00:00Z" else iso
            Instant.parse(normalized)
        }
    }

    fun formatLocalDate(date: LocalDate): String = localDateFormatter.format(date)

    fun parseLocalDate(raw: String): LocalDate {
        val datePart = if (raw.length >= 10) raw.substring(0, 10) else raw
        return LocalDate.parse(datePart, localDateFormatter)
    }

    fun startOfDayUtcIso(date: LocalDate): String = "${formatLocalDate(date)}T00:00:00Z"

    fun middayUtcIso(date: LocalDate): String = "${formatLocalDate(date)}T12:00:00Z"

    fun localDateFromUtcIso(iso: String): LocalDate {
        return parseUtcIso(iso).atOffset(ZoneOffset.UTC).toLocalDate()
    }

    fun todayUtc(): LocalDate = LocalDate.now(ZoneOffset.UTC)

    /**
     * Computes the active financial month period for a given reference date and configured
     * firstDayOfMonth (clamped to 1..28).
     */
    fun financialMonthRange(referenceDate: LocalDate, firstDayOfMonth: Int): DateRange {
        val startDay = firstDayOfMonth.coerceIn(1, 28)
        val periodStart = if (referenceDate.dayOfMonth >= startDay) {
            referenceDate.withDayOfMonth(startDay)
        } else {
            referenceDate.minusMonths(1).withDayOfMonth(startDay)
        }
        val periodEnd = periodStart.plusMonths(1).minusDays(1)
        return DateRange(startDate = periodStart, endDate = periodEnd)
    }

    fun previousFinancialMonthRange(current: DateRange, firstDayOfMonth: Int): DateRange {
        val startDay = firstDayOfMonth.coerceIn(1, 28)
        val prevStart = current.startDate.minusMonths(1).withDayOfMonth(startDay)
        val prevEnd = current.startDate.minusDays(1)
        return DateRange(startDate = prevStart, endDate = prevEnd)
    }

    /**
     * Advances a recurring rule date with proper end-of-month clamping (e.g., dayOfMonth = 31
     * becomes Feb 28/29 and returns to Mar 31 on the following month).
     */
    fun advanceRecurringDate(
        currentDueDate: LocalDate,
        frequency: RecurringFrequency,
        intervalCount: Int,
        preferredDayOfMonth: Int? = null,
    ): LocalDate {
        val step = intervalCount.coerceAtLeast(1).toLong()
        return when (frequency) {
            RecurringFrequency.DAILY -> currentDueDate.plusDays(step)
            RecurringFrequency.WEEKLY -> currentDueDate.plusWeeks(step)
            RecurringFrequency.CUSTOM_DAYS -> currentDueDate.plusDays(step)
            RecurringFrequency.MONTHLY -> {
                val targetYm = YearMonth.from(currentDueDate).plusMonths(step)
                val desiredDay = (preferredDayOfMonth ?: currentDueDate.dayOfMonth).coerceIn(1, 31)
                targetYm.atDay(desiredDay.coerceAtMost(targetYm.lengthOfMonth()))
            }
            RecurringFrequency.YEARLY -> {
                val targetYear = currentDueDate.year + step.toInt()
                val targetYm = YearMonth.of(targetYear, currentDueDate.month)
                val desiredDay = (preferredDayOfMonth ?: currentDueDate.dayOfMonth).coerceIn(1, 31)
                targetYm.atDay(desiredDay.coerceAtMost(targetYm.lengthOfMonth()))
            }
        }
    }

    fun nextOccurrenceOfDayOfMonth(referenceDate: LocalDate, dayOfMonth: Int): LocalDate {
        val clampedDay = dayOfMonth.coerceIn(1, 31)
        val currentYm = YearMonth.from(referenceDate)
        val candidateThisMonth = currentYm.atDay(clampedDay.coerceAtMost(currentYm.lengthOfMonth()))
        return if (!candidateThisMonth.isBefore(referenceDate)) {
            candidateThisMonth
        } else {
            val nextYm = currentYm.plusMonths(1)
            nextYm.atDay(clampedDay.coerceAtMost(nextYm.lengthOfMonth()))
        }
    }

    fun formatTimestampForDisplay(isoUtc: String): String {
        val ldt = LocalDateTime.ofInstant(parseUtcIso(isoUtc), ZoneOffset.UTC)
        return DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").format(ldt)
    }
}
