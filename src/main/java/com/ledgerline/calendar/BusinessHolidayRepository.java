package com.ledgerline.calendar;

import java.time.LocalDate;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BusinessHolidayRepository extends JpaRepository<BusinessHoliday, LocalDate> {

    @Query("select h.holidayDate from BusinessHoliday h")
    Set<LocalDate> findAllHolidayDates();
}
