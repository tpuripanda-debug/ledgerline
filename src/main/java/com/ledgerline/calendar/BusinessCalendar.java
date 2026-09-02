package com.ledgerline.calendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/**
 * Weekend + holiday aware business calendar. Backs the T+1 settlement-date
 * calculation: settlement date is the next business day strictly after the
 * trade date, skipping Saturdays, Sundays and configured holidays.
 *
 * Holidays are cached in memory and refreshed lazily; the table is small and
 * changes rarely, so a full reload on cache miss is fine for this service's
 * scale.
 */
@Component
public class BusinessCalendar {

    private final BusinessHolidayRepository holidayRepository;
    private final AtomicReference<Set<LocalDate>> holidayCache = new AtomicReference<>();

    public BusinessCalendar(BusinessHolidayRepository holidayRepository) {
        this.holidayRepository = holidayRepository;
    }

    public boolean isBusinessDay(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
            return false;
        }
        return !holidays().contains(date);
    }

    /** Returns the next business day strictly after {@code date}. */
    public LocalDate nextBusinessDay(LocalDate date) {
        LocalDate candidate = date.plusDays(1);
        while (!isBusinessDay(candidate)) {
            candidate = candidate.plusDays(1);
        }
        return candidate;
    }

    /** T+1 settlement date for a trade captured on {@code tradeDate}. */
    public LocalDate settlementDateFor(LocalDate tradeDate) {
        return nextBusinessDay(tradeDate);
    }

    public void invalidateCache() {
        holidayCache.set(null);
    }

    private Set<LocalDate> holidays() {
        Set<LocalDate> cached = holidayCache.get();
        if (cached == null) {
            cached = holidayRepository.findAllHolidayDates();
            holidayCache.set(cached);
        }
        return cached;
    }
}
