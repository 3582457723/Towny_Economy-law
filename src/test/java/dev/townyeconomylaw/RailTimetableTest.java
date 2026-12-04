package dev.townyeconomylaw;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RailTimetableTest {
    @Test
    void interpretsClockMinutesOnTheGameCalendarAndAdvancesToTheNextDay() {
        int minute = RailTimetable.parseClock("06:01");
        RailTimetable.Occurrence today = RailTimetable.nextOccurrence(6_000, minute, 0);
        assertEquals("06:01", today.display());
        assertEquals(17, today.waitTicks());

        RailTimetable.Occurrence tomorrow = RailTimetable.nextOccurrence(today.departureTick() + 1, minute, 0);
        assertEquals("翌日 06:01", tomorrow.display());
        assertEquals(23_999, tomorrow.waitTicks());
    }

    @Test
    void retainsPublishedTimeWhenDelayCrossesMidnight() {
        int minute = RailTimetable.parseClock("23:55");
        RailTimetable.Occurrence delayed = RailTimetable.nextOccurrence(23_000, minute, 10);
        assertEquals("23:55", RailTimetable.formatTick(delayed.scheduledTick()));
        assertEquals("翌日 00:05", delayed.display());

        RailTimetable.Occurrence afterMidnight = RailTimetable.nextOccurrence(24_001, minute, 10);
        assertEquals(delayed.departureTick(), afterMidnight.departureTick());
        assertEquals("00:05", afterMidnight.display());
    }

    @Test
    void doesNotScheduleADepartureFromBeforeTheCalendarStarted() {
        int minuteAtIntermediateStation = RailTimetable.parseClock("23:55") + 20;
        RailTimetable.Occurrence first = RailTimetable.nextOccurrence(0, minuteAtIntermediateStation, 0);
        assertEquals("翌日 00:15", first.display());
        assertEquals(24_250, first.departureTick());
    }

    @Test
    void rejectsMalformedClockTimes() {
        assertEquals(1439, RailTimetable.parseClock("23:59"));
        assertThrows(State.Rejected.class, () -> RailTimetable.parseClock("24:00"));
        assertThrows(State.Rejected.class, () -> RailTimetable.parseClock("9:30"));
        assertThrows(State.Rejected.class, () -> RailTimetable.parseClock("09:60"));
    }
}
