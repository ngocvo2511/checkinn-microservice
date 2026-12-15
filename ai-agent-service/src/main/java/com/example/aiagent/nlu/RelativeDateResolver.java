package com.example.aiagent.nlu;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.regex.*;

/**
 * Code-owned civil-date arithmetic for model-extracted stay spans. The model never computes a date the server trusts:
 * it only names the expression; this class verifies the literal span and computes the dates in Asia/Ho_Chi_Minh with
 * {@link LocalDate} arithmetic (no elapsed-millisecond reinterpretation).
 *
 * <p>Confirmation rule (decision 04/12/2026): today/tomorrow/day after tomorrow and complete dates with a year are
 * applied directly; year-less dates, weekends ("cuối tuần này" = Saturday→Sunday, one night; asked again when today is
 * already Saturday/Sunday) and "N ngày nữa" are proposals that need the user's confirmation.
 */
public final class RelativeDateResolver {
    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public enum Relative { TODAY, TOMORROW, DAY_AFTER_TOMORROW, THIS_WEEKEND, NEXT_WEEKEND, IN_DAYS }
    /** checkOut may be null (only an arrival was expressed). */
    public record Stay(LocalDate checkIn, LocalDate checkOut, boolean needsConfirmation) {
        public Stay { Objects.requireNonNull(checkIn); }
        Stay withNights(int nights) { return new Stay(checkIn, checkIn.plusDays(nights), needsConfirmation); }
    }
    private static final String COUNT = "([0-9]{1,3}|mot|hai|ba|bon|nam|sau|bay|tam|chin|muoi(?: [a-z]+)?|[a-z]+ muoi(?: [a-z]+)?)";
    // Applied without confirmation, so the whole span must be the time phrase itself: "mai" inside a place name
    // ("Mai Châu", "Hoa Mai") or any other extra word is not "tomorrow" (review fix 05/12/2026).
    private static final String FROM = "(?:(?:bat dau )?(?:tu|vao) )?";
    private static final String PART = "(?:sang|trua|chieu|toi|dem)";
    private static final Pattern TODAY = Pattern.compile(FROM + "(?:hom nay|(?:" + PART + ") nay)");
    private static final Pattern TOMORROW = Pattern.compile(FROM + "(?:" + PART + " )?(?:ngay )?mai(?: " + PART + ")?");
    private static final Pattern DAY_AFTER = Pattern.compile(FROM + "(?:" + PART + " )?(?:ngay kia|ngay mot)(?: " + PART + ")?");
    private static final Pattern THIS_WEEKEND = Pattern.compile("(?<![a-z])cuoi tuan(?! (?:sau|toi))(?![a-z])");
    private static final Pattern NEXT_WEEKEND = Pattern.compile("(?<![a-z])cuoi tuan (?:sau|toi)(?![a-z])");
    private static final Pattern IN_DAYS = Pattern.compile("(?<![a-z0-9])" + COUNT + " ngay (?:nua|toi)(?![a-z])");
    private static final Pattern NIGHTS = Pattern.compile("(?<![a-z0-9])" + COUNT + " dem(?![a-z])");
    private static final Pattern WRITTEN = Pattern.compile("ngay ([0-9]{1,2}) thang ([0-9]{1,2})(?! ?/)(?: nam ([0-9]{4}))?");
    private static final Pattern SHORT_RANGE = Pattern.compile("(?<![0-9/])([0-9]{1,2}) ?[-–] ?([0-9]{1,2})/([0-9]{1,2})(?:/([0-9]{4}))?(?![0-9/])");
    private static final Pattern DATE = Pattern.compile("(?<![0-9/])([0-9]{1,2})/([0-9]{1,2})(?:/([0-9]{4}))?(?![0-9/])");
    private RelativeDateResolver() {}

    /** Today's civil date in the domain zone (same rule as {@code SearchCriteriaState} "Past stay"). */
    public static LocalDate today(Clock clock) { return LocalDate.now(clock.withZone(ZONE)); }

    /** True only when the normalized span literally says the named expression (and the same day count). */
    public static boolean expresses(Relative relative, Integer days, String span) {
        return switch (relative) {
            case TODAY -> days == null && (TODAY.matcher(phrase(span)).matches() || dayInside(span) == Relative.TODAY);
            case TOMORROW -> days == null && (TOMORROW.matcher(phrase(span)).matches() || dayInside(span) == Relative.TOMORROW);
            case DAY_AFTER_TOMORROW -> days == null && (DAY_AFTER.matcher(phrase(span)).matches() || dayInside(span) == Relative.DAY_AFTER_TOMORROW);
            case THIS_WEEKEND -> days == null && THIS_WEEKEND.matcher(span).find();
            case NEXT_WEEKEND -> days == null && NEXT_WEEKEND.matcher(span).find();
            case IN_DAYS -> {
                var m = IN_DAYS.matcher(span);
                yield days != null && m.find() && count(m.group(1)) == days && !m.find();
            }
        };
    }

    private static String phrase(String span) { return span.replaceAll("[\\s.,!?;:]+", " ").strip(); }

    /**
     * v3: a span longer than the day phrase (a model may copy the whole sentence) still names a day when it contains
     * exactly one of the same expressions with "ngày"/"hôm" or ending in "nay" ("ngày mai", "ngày kia", "hôm nay", "tối nay").
     * A bare or part-of-day "mai" counts only as the whole span, so "Mai Châu" / "tới Mai Châu" is never tomorrow.
     */
    private static Relative dayInside(String span) {
        String text = phrase(span);
        Relative found = null;
        for (var entry : List.of(Map.entry(TODAY, Relative.TODAY), Map.entry(TOMORROW, Relative.TOMORROW), Map.entry(DAY_AFTER, Relative.DAY_AFTER_TOMORROW))) {
            var m = Pattern.compile("(?<![a-z])(?:" + entry.getKey().pattern() + ")(?![a-z])").matcher(text);
            while (m.find()) {
                // "ngày mai", "ngày kia", "hôm nay", "tối nay": yes. "tối mai" could be "tới Mai Châu": only as the whole span.
                if (!RegexCache.matches(m.group(), ".*\\b(?:ngay|hom) .*|.* nay")) continue;
                if (found != null && found != entry.getValue()) return null;
                found = entry.getValue();
            }
        }
        return found;
    }

    /**
     * v5 (decision 08/12/2026, live-eval v4 HOLD4-012): true when the normalized span holds a digit or a date/time phrase
     * this resolver or the regex grammar reads ("cuối tuần sau", "tối mai", "ngày kia", "hai ngày nữa", "2 đêm", "20/4",
     * "tháng sau"). A model OTHER item with such a span is asked again, never dropped. A bare "mai" is not enough (a name:
     * "hoa mai", "Mai Châu"); a false positive only asks again.
     */
    public static boolean mentionsDate(String span) {
        String text = phrase(span);
        if (RegexCache.matches(text, ".*[0-9].*")) return true;
        for (var day : List.of(TODAY, TOMORROW, DAY_AFTER)) {
            var m = Pattern.compile("(?<![a-z])(?:" + day.pattern() + ")(?![a-z])").matcher(text);
            while (m.find()) if (!RegexCache.matches(m.group(), "(?:(?:bat dau )?(?:tu|vao) )?mai")) return true;
        }
        return THIS_WEEKEND.matcher(text).find() || NEXT_WEEKEND.matcher(text).find() || IN_DAYS.matcher(text).find()
                || NIGHTS.matcher(text).find() || VietnameseParser.DATE_WORDS.matcher(text).find();
    }

    /**
     * v6 (ADV6-011, a fault of the default regex path): a day phrase of this resolver (today / tomorrow / the day after,
     * without "từ"/"vào") standing right after one of the given nouns, optionally "tên" or an opening quote ("Khách sạn
     * Ngày Mai", "Homestay Hôm Nay") may be a name. Only a phrase that names a day on its own counts (same rule as
     * {@code dayInside}: with "ngày"/"hôm" or ending in "nay"), so "Khách sạn Mai Hương" is not one. Callers ask again.
     */
    public static boolean dayRightAfter(String normalized, String nouns) {
        for (var day : List.of(TODAY, TOMORROW, DAY_AFTER)) {
            var m = Pattern.compile("(?<![a-z])(?:" + nouns + ")(?: ten)? [\"“]?(" + day.pattern().substring(FROM.length()) + ")(?![a-z])").matcher(normalized);
            while (m.find()) if (RegexCache.matches(m.group(1), ".*\\b(?:ngay|hom) .*|.* nay")) return true;
        }
        return false;
    }

    /** Empty when the expression is ambiguous for today ("cuối tuần này" on a Saturday or Sunday). */
    public static Optional<Stay> relative(Relative relative, Integer days, LocalDate today) {
        return switch (relative) {
            case TODAY -> Optional.of(new Stay(today, null, false));
            case TOMORROW -> Optional.of(new Stay(today.plusDays(1), null, false));
            case DAY_AFTER_TOMORROW -> Optional.of(new Stay(today.plusDays(2), null, false));
            case IN_DAYS -> days == null || days < 1 || days > 365 ? Optional.empty() : Optional.of(new Stay(today.plusDays(days), null, true));
            case THIS_WEEKEND -> weekendDay(today) ? Optional.empty() : Optional.of(weekend(today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))));
            case NEXT_WEEKEND -> {
                var saturday = today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY));
                yield Optional.of(weekend(weekendDay(today) ? saturday : saturday.plusWeeks(1)));
            }
        };
    }
    private static boolean weekendDay(LocalDate day) { return day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY; }
    private static Stay weekend(LocalDate saturday) { return new Stay(saturday, saturday.plusDays(1), true); }

    /** Number of nights literally stated in the normalized span ("2 đêm", "hai đêm"); empty when absent or repeated. */
    public static OptionalInt nights(String span) {
        var m = NIGHTS.matcher(span);
        if (!m.find()) return OptionalInt.empty();
        int value; try { value = count(m.group(1)); } catch (IllegalArgumentException invalid) { return OptionalInt.empty(); }
        return m.find() ? OptionalInt.empty() : OptionalInt.of(value);
    }

    private static final Pattern NIGHTS_REPLY = Pattern.compile("(?:(?:minh|toi|chung minh|chung toi) )?(?:se )?(?:(?:o|nghi|luu tru|o lai) )?"
            + COUNT + " dem(?: (?:thoi|nhe|nha|a))?");
    /**
     * A bare length-of-stay reply ("ở 2 đêm", "hai đêm nhé") and nothing else; 1..30 nights. Used only to complete a
     * check-in proposal the server already holds, never as a date on its own.
     */
    public static OptionalInt nightsReply(String utterance) {
        var m = NIGHTS_REPLY.matcher(phrase(VietnameseParser.normalize(VietnameseExtraction.literalUtterance(utterance))));
        if (!m.matches()) return OptionalInt.empty();
        int value; try { value = count(m.group(1)); } catch (IllegalArgumentException invalid) { return OptionalInt.empty(); }
        return value < 1 || value > 30 ? OptionalInt.empty() : OptionalInt.of(value);
    }

    /**
     * Code parse of an absolute span: one date or a range in d/M[/yyyy], d-d/M[/yyyy] or "ngày d tháng M [năm y]". A
     * year-less date takes its next occurrence on/after today (needs confirmation); a year-less check-out follows the
     * check-in year (rolled forward when earlier). Invalid calendar dates, three or more dates → empty.
     */
    public static Optional<Stay> absolute(String span, LocalDate today) {
        try {
            String text = VietnameseNumbers.normalizeGrammar(span);
            text = WRITTEN.matcher(text).replaceAll(m -> m.group(1) + "/" + m.group(2) + (m.group(3) == null ? "" : "/" + m.group(3)));
            text = SHORT_RANGE.matcher(text).replaceAll(m -> {
                String year = m.group(4) == null ? "" : "/" + m.group(4);
                return m.group(1) + "/" + m.group(3) + year + " den " + m.group(2) + "/" + m.group(3) + year;
            });
            var found = new ArrayList<int[]>();
            var m = DATE.matcher(text);
            while (m.find()) found.add(new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), m.group(3) == null ? -1 : Integer.parseInt(m.group(3))});
            if (found.isEmpty() || found.size() > 2) return Optional.empty();
            boolean inferred = false;
            int[] first = found.getFirst();
            int[] second = found.size() == 2 ? found.get(1) : null;
            // "28/12 - 2/1/2027": a year-less check-in takes the check-out year, one year earlier when it would
            // otherwise fall after the check-out. Still a proposal (the year was not stated).
            if (first[2] < 0 && second != null && second[2] > 0) {
                first[2] = LocalDate.of(second[2], first[1], first[0]).isAfter(LocalDate.of(second[2], second[1], second[0])) ? second[2] - 1 : second[2];
                inferred = true;
            }
            LocalDate checkIn;
            if (first[2] < 0) {
                inferred = true;
                checkIn = LocalDate.of(today.getYear(), first[1], first[0]);
                if (checkIn.isBefore(today)) checkIn = LocalDate.of(today.getYear() + 1, first[1], first[0]);
            } else checkIn = LocalDate.of(first[2], first[1], first[0]);
            if (second == null) return Optional.of(new Stay(checkIn, null, inferred));
            LocalDate checkOut;
            if (second[2] < 0) {
                inferred = true;
                checkOut = LocalDate.of(checkIn.getYear(), second[1], second[0]);
                if (checkOut.isBefore(checkIn)) checkOut = LocalDate.of(checkIn.getYear() + 1, second[1], second[0]);
            } else checkOut = LocalDate.of(second[2], second[1], second[0]);
            return Optional.of(new Stay(checkIn, checkOut, inferred));
        } catch (DateTimeException | IllegalArgumentException | ArithmeticException invalid) { return Optional.empty(); }
    }
    private static int count(String value) { return VietnameseNumbers.integer(value); }

    // ------------------------------------------------------------------ contract v4 (phase 10 step 2, decision 2026-12-15)
    // Group A (date format) patterns only: they read the weekday, the week and the day numbers back from the model's span;
    // they never decide what a sentence means. Every result below is a proposal the user confirms.
    private static final Map<DayOfWeek, Pattern> WEEKDAY_WORDS = Map.of(
            DayOfWeek.MONDAY, Pattern.compile("(?<![a-z])thu (?:2|hai)(?![a-z0-9])"),
            DayOfWeek.TUESDAY, Pattern.compile("(?<![a-z])thu (?:3|ba)(?![a-z0-9])"),
            DayOfWeek.WEDNESDAY, Pattern.compile("(?<![a-z])thu (?:4|tu)(?![a-z0-9])"),
            DayOfWeek.THURSDAY, Pattern.compile("(?<![a-z])thu (?:5|nam)(?![a-z0-9])"),
            DayOfWeek.FRIDAY, Pattern.compile("(?<![a-z])thu (?:6|sau)(?![a-z0-9])"),
            DayOfWeek.SATURDAY, Pattern.compile("(?<![a-z])thu (?:7|bay)(?![a-z0-9])"),
            DayOfWeek.SUNDAY, Pattern.compile("(?<![a-z])(?:chu nhat|cn)(?![a-z0-9])"));
    private static final Pattern NEXT_WEEK = Pattern.compile("(?<![a-z])tuan (?:sau|toi)(?![a-z])");
    private static final Pattern OTHER_WEEK = Pattern.compile("(?<![a-z])tuan (?:sau|toi|truoc|nua)(?![a-z])");
    private static final Pattern NEXT_MONTH = Pattern.compile("(?<![a-z])thang (?:sau|toi)(?![a-z])");
    private static final Pattern UNTIL_END = Pattern.compile("(?<![a-z])het(?![a-z])");
    private static final Pattern DAY_NUMBER = Pattern.compile("(?<![0-9/])([0-9]{1,2})(?![0-9/])");

    /**
     * v4 WEEKDAY: the normalized span names exactly that weekday once, with "tuần sau/tới" when {@code next} and with no other
     * week word otherwise. THIS = that day of the current Monday-to-Sunday week, empty when it is already past; NEXT = that
     * day of the next calendar week (decision 2026-12-15).
     */
    public static Optional<LocalDate> weekday(DayOfWeek weekday, boolean next, String normalizedSpan, LocalDate today) {
        String text = phrase(normalizedSpan);
        for (var entry : WEEKDAY_WORDS.entrySet()) {
            var m = entry.getValue().matcher(text);
            int found = 0; while (m.find()) found++;
            if (entry.getKey() == weekday ? found != 1 : found != 0) return Optional.empty();
        }
        if (next != NEXT_WEEK.matcher(text).find() || !next && OTHER_WEEK.matcher(text).find()) return Optional.empty();
        var monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(next ? 1 : 0);
        var day = monday.plusDays(weekday.getValue() - 1L);
        return day.isBefore(today) ? Optional.empty() : Optional.of(day);
    }
    /** v4 DAY_OF_NEXT_MONTH: "tháng sau/tới" and exactly the stated day numbers in the span; days of the month after today's. */
    public static Optional<Stay> dayOfNextMonth(int firstDay, Integer lastDay, String normalizedSpan, LocalDate today) {
        try {
            String text = VietnameseNumbers.normalizeGrammar(phrase(normalizedSpan));
            if (!NEXT_MONTH.matcher(text).find() || !dayNumbers(text).equals(lastDay == null ? List.of(firstDay) : List.of(firstDay, lastDay))) return Optional.empty();
            var month = today.plusMonths(1).withDayOfMonth(1);
            var checkIn = month.withDayOfMonth(firstDay);
            if (lastDay == null) return Optional.of(new Stay(checkIn, null, true));
            var checkOut = month.withDayOfMonth(lastDay);
            return checkOut.isAfter(checkIn) ? Optional.of(new Stay(checkIn, checkOut, true)) : Optional.empty();
        } catch (DateTimeException | IllegalArgumentException | ArithmeticException invalid) { return Optional.empty(); }
    }
    /**
     * v4 UNTIL_END_OF_DAY ("từ 24 đến hết 26/3"): "hết" before one written date d/M[/y] whose day is {@code lastDay}, and the bare
     * {@code firstDay} before it; check-in firstDay/M, check-out the day after lastDay. A year-less date takes its next occurrence.
     */
    public static Optional<Stay> untilEndOfDay(int firstDay, int lastDay, String normalizedSpan, LocalDate today) {
        try {
            String text = VietnameseNumbers.normalizeGrammar(phrase(normalizedSpan));
            var end = UNTIL_END.matcher(text);
            if (!end.find()) return Optional.empty();
            var dates = DATE.matcher(text); var found = new ArrayList<int[]>();
            while (dates.find()) found.add(new int[]{Integer.parseInt(dates.group(1)), Integer.parseInt(dates.group(2)), dates.group(3) == null ? -1 : Integer.parseInt(dates.group(3)), dates.start()});
            if (found.size() != 1 || found.getFirst()[0] != lastDay || found.getFirst()[3] < end.end()) return Optional.empty();
            if (!dayNumbers(text.substring(0, end.start())).equals(List.of(firstDay)) || firstDay >= lastDay) return Optional.empty();
            int month = found.getFirst()[1], year = found.getFirst()[2];
            var last = year > 0 ? LocalDate.of(year, month, lastDay) : LocalDate.of(today.getYear(), month, lastDay);
            if (year < 0 && last.isBefore(today)) last = last.plusYears(1);
            var checkIn = last.withDayOfMonth(firstDay);
            return Optional.of(new Stay(checkIn, last.plusDays(1), true));
        } catch (DateTimeException | IllegalArgumentException | ArithmeticException invalid) { return Optional.empty(); }
    }
    private static List<Integer> dayNumbers(String text) {
        var out = new ArrayList<Integer>(); var m = DAY_NUMBER.matcher(text);
        while (m.find()) out.add(Integer.parseInt(m.group(1)));
        return out;
    }
}
