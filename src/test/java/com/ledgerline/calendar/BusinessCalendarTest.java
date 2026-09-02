package com.ledgerline.calendar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BusinessCalendarTest {

    @Mock
    private BusinessHolidayRepository holidayRepository;

    private BusinessCalendar calendar;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(holidayRepository.findAllHolidayDates())
                .thenReturn(Set.of(LocalDate.of(2026, 1, 1))); // New Year's Day, a Thursday
        calendar = new BusinessCalendar(holidayRepository);
    }

    @Test
    void weekdayIsBusinessDay() {
        // Tuesday
        assertThat(calendar.isBusinessDay(LocalDate.of(2026, 9, 1))).isTrue();
    }

    @Test
    void weekendIsNotBusinessDay() {
        assertThat(calendar.isBusinessDay(LocalDate.of(2026, 9, 5))).isFalse(); // Saturday
        assertThat(calendar.isBusinessDay(LocalDate.of(2026, 9, 6))).isFalse(); // Sunday
    }

    @Test
    void configuredHolidayIsNotBusinessDay() {
        assertThat(calendar.isBusinessDay(LocalDate.of(2026, 1, 1))).isFalse();
    }

    @Test
    void settlementDateSkipsWeekend() {
        // Friday trade -> settles Monday (T+1 business day)
        LocalDate friday = LocalDate.of(2026, 9, 4);
        assertThat(calendar.settlementDateFor(friday)).isEqualTo(LocalDate.of(2026, 9, 7));
    }

    @Test
    void settlementDateSkipsHoliday() {
        // Trade dated Wed Dec 31 2025 -> next day Jan 1 2026 is a holiday -> settles Jan 2
        LocalDate wednesday = LocalDate.of(2025, 12, 31);
        assertThat(calendar.settlementDateFor(wednesday)).isEqualTo(LocalDate.of(2026, 1, 2));
    }

    @Test
    void ordinaryWeekdaySettlesNextDay() {
        LocalDate tuesday = LocalDate.of(2026, 9, 8);
        assertThat(calendar.settlementDateFor(tuesday)).isEqualTo(LocalDate.of(2026, 9, 9));
    }
}
