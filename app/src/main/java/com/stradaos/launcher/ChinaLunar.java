package com.stradaos.launcher;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Pure Java 1900-2100 Chinese Lunar calendar, GanZhi/zodiac, 24 solar terms (UTC+8),
 * and traditional/solar festival badges. Zero Android or java.time dependencies (API 16+ safe).
 *
 * Bitmask layout for LUNAR_INFO[year - 1900]:
 * - bit 16 (0x10000): leap month has 30 days if set, else 29 days
 * - bits 15..4: months 1..12 have 30 days if set, else 29 days
 * - bits 3..0: leap month number (1..12), or 0 when the year has no leap month
 *
 * Table and solar-term math are generated clean-room from Meeus astronomical formulas (UTC+8).
 */
public final class ChinaLunar {
    public static final int MIN_YEAR = 1900;
    public static final int MAX_YEAR = 2100;

    // Solar 1900-01-31 corresponds to lunar 1900-01-01.
    private static final long BASE_CIVIL_DAY = daysFromCivil(1900, 1, 31);
    private static final TimeZone CST_TZ = TimeZone.getTimeZone("GMT+08:00");

    private static final String[] HEAVENLY_STEMS = {
        "甲", "乙", "丙", "丁", "戊", "己", "庚", "辛", "壬", "癸"
    };
    private static final String[] EARTHLY_BRANCHES = {
        "子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥"
    };
    private static final String[] ZODIAC_ANIMALS = {
        "鼠", "牛", "虎", "兔", "龙", "蛇", "马", "羊", "猴", "鸡", "狗", "猪"
    };
    private static final String[] MONTH_NAMES = {
        "", "正月", "二月", "三月", "四月", "五月", "六月",
        "七月", "八月", "九月", "十月", "冬月", "腊月"
    };
    private static final String[] DAY_ONES = {
        "", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十"
    };
    // Ordered starting at Xiaohan (285 deg) — two solar terms per Gregorian month.
    private static final String[] SOLAR_TERMS = {
        "小寒", "大寒", "立春", "雨水", "惊蛰", "春分",
        "清明", "谷雨", "立夏", "小满", "芒种", "夏至",
        "小暑", "大暑", "立秋", "处暑", "白露", "秋分",
        "寒露", "霜降", "立冬", "小雪", "大雪", "冬至"
    };

    private static final int[] LUNAR_INFO = {
        0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2, // 1900
        0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d295, 0x0b550, 0x056a0, 0x0ada2, 0x095b0, 0x14977, // 1910
        0x049b0, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970, // 1920
        0x06566, 0x0d4a0, 0x0ea50, 0x16a95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950, // 1930
        0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557, // 1940
        0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0, // 1950
        0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0, // 1960
        0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6, // 1970
        0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570, // 1980
        0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x05ac0, 0x0ab60, 0x096d5, 0x092e0, // 1990
        0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5, // 2000
        0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x052b0, 0x0a930, // 2010
        0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260, 0x0ea65, 0x0d530, // 2020
        0x05aa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45, // 2030
        0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0, // 2040
        0x14b63, 0x09370, 0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06aa0, 0x1a6c4, 0x0aae0, // 2050
        0x092e0, 0x0d2e3, 0x0c960, 0x0d557, 0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4, // 2060
        0x052d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50, 0x055a0, 0x0aba4, 0x0a5b0, 0x052b0, // 2070
        0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570, 0x054e4, 0x0d160, // 2080
        0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252, // 2090
        0x0d520  // 2100
    };

    public static final class LunarDate {
        public final int lunarYear;
        public final int lunarMonth;
        public final int lunarDay;
        public final boolean isLeapMonth;
        public final String ganZhiYear;
        public final String zodiac;
        public final String monthText;
        public final String dayText;
        public final String solarTerm;
        public final String festival;

        public LunarDate(int lunarYear, int lunarMonth, int lunarDay, boolean isLeapMonth,
                         String ganZhiYear, String zodiac, String monthText, String dayText,
                         String solarTerm, String festival) {
            this.lunarYear = lunarYear;
            this.lunarMonth = lunarMonth;
            this.lunarDay = lunarDay;
            this.isLeapMonth = isLeapMonth;
            this.ganZhiYear = ganZhiYear == null ? "" : ganZhiYear;
            this.zodiac = zodiac == null ? "" : zodiac;
            this.monthText = monthText == null ? "" : monthText;
            this.dayText = dayText == null ? "" : dayText;
            this.solarTerm = solarTerm == null ? "" : solarTerm;
            this.festival = festival == null ? "" : festival;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append(ganZhiYear).append(zodiac).append("年 ").append(monthText).append(dayText);
            if (festival.length() > 0) sb.append(" · ").append(festival);
            else if (solarTerm.length() > 0) sb.append(" · ").append(solarTerm);
            return sb.toString();
        }
    }

    private ChinaLunar() { }

    /**
     * Converts a Gregorian calendar date (year 1900..2100, month 1..12, day 1..31)
     * into a Chinese LunarDate with GanZhi year, zodiac, 24 solar terms, and festivals.
     * Returns null when outside the supported range or invalid.
     */
    public static LunarDate fromSolar(int year, int month1Based, int day) {
        if (year < MIN_YEAR || year > MAX_YEAR || month1Based < 1 || month1Based > 12
                || day < 1 || day > solarMonthDays(year, month1Based)) {
            return null;
        }
        long offset = daysFromCivil(year, month1Based, day) - BASE_CIVIL_DAY;
        if (offset < 0) return null;

        int lunarYear = MIN_YEAR;
        int daysInYear = 0;
        while (lunarYear <= MAX_YEAR) {
            daysInYear = yearDays(lunarYear);
            if (offset < daysInYear) break;
            offset -= daysInYear;
            lunarYear++;
        }
        if (lunarYear > MAX_YEAR) return null;

        int leapMonth = leapMonth(lunarYear);
        boolean isLeap = false;
        int lunarMonth = 1;
        for (int i = 1; i <= 12; i++) {
            int md = monthDays(lunarYear, i);
            if (offset < md) {
                lunarMonth = i;
                break;
            }
            offset -= md;
            if (leapMonth > 0 && i == leapMonth) {
                int ld = leapDays(lunarYear);
                if (offset < ld) {
                    lunarMonth = i;
                    isLeap = true;
                    break;
                }
                offset -= ld;
            }
        }
        int lunarDay = (int) offset + 1;

        int stemIdx = ((lunarYear - 4) % 10 + 10) % 10;
        int branchIdx = ((lunarYear - 4) % 12 + 12) % 12;
        String ganZhi = HEAVENLY_STEMS[stemIdx] + EARTHLY_BRANCHES[branchIdx];
        String zodiac = ZODIAC_ANIMALS[branchIdx];
        String monthText = (isLeap ? "闰" : "") + MONTH_NAMES[lunarMonth];
        String dayText = formatDay(lunarDay);
        String solarTerm = findSolarTerm(year, month1Based, day);
        String festival = findFestival(year, month1Based, day, lunarYear, lunarMonth, lunarDay, isLeap, solarTerm);

        return new LunarDate(lunarYear, lunarMonth, lunarDay, isLeap,
                ganZhi, zodiac, monthText, dayText, solarTerm, festival);
    }

    /**
     * Formats a concise Chinese status-bar / card badge for the given solar date.
     */
    public static String formatBadge(int year, int month1Based, int day) {
        LunarDate d = fromSolar(year, month1Based, day);
        return d == null ? "" : d.toString();
    }

    /**
     * Formats today's Chinese Lunar badge using UTC+8 (China Standard Time).
     */
    public static String formatTodayBadge() {
        Calendar cal = Calendar.getInstance(CST_TZ);
        return formatBadge(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    // ── Lookup helpers ──

    private static int yearDays(int y) {
        int info = LUNAR_INFO[y - MIN_YEAR];
        int sum = 348; // 12 * 29
        for (int mask = 0x8000; mask > 0x8; mask >>= 1) {
            if ((info & mask) != 0) sum++;
        }
        return sum + leapDays(y);
    }

    private static int leapMonth(int y) {
        return LUNAR_INFO[y - MIN_YEAR] & 0x0F;
    }

    private static int leapDays(int y) {
        if (leapMonth(y) == 0) return 0;
        return (LUNAR_INFO[y - MIN_YEAR] & 0x10000) != 0 ? 30 : 29;
    }

    private static int monthDays(int y, int m) {
        return (LUNAR_INFO[y - MIN_YEAR] & (0x10000 >> m)) != 0 ? 30 : 29;
    }

    private static String formatDay(int d) {
        if (d <= 0 || d > 30) return "";
        if (d <= 10) return "初" + DAY_ONES[d];
        if (d < 20) return "十" + DAY_ONES[d - 10];
        if (d == 20) return "二十";
        if (d < 30) return "廿" + DAY_ONES[d - 20];
        return "三十";
    }

    private static String findFestival(int sYear, int sMonth, int sDay,
                                       int lYear, int lMonth, int lDay,
                                       boolean isLeap, String solarTerm) {
        if (!isLeap) {
            if (lMonth == 1 && lDay == 1) return "春节";
            if (lMonth == 1 && lDay == 15) return "元宵";
            if (lMonth == 5 && lDay == 5) return "端午";
            if (lMonth == 7 && lDay == 7) return "七夕";
            if (lMonth == 8 && lDay == 15) return "中秋";
            if (lMonth == 9 && lDay == 9) return "重阳";
            if (lMonth == 12 && lDay == 8) return "腊八";
            if (lMonth == 12 && lDay == monthDays(lYear, 12)) return "除夕";
        }
        if ("清明".equals(solarTerm)) return "清明";
        if (sMonth == 1 && sDay == 1) return "元旦";
        if (sMonth == 5 && sDay == 1) return "劳动节";
        if (sMonth == 10 && sDay == 1) return "国庆节";
        return "";
    }

    // ── Clean-room Meeus solar longitude for 24 solar terms (UTC+8) ──

    private static String findSolarTerm(int year, int month1Based, int day) {
        long targetDay = daysFromCivil(year, month1Based, day);
        int idx0 = (month1Based - 1) * 2;
        for (int k = 0; k < 2; k++) {
            int idx = idx0 + k;
            double lonDeg = (285.0 + idx * 15.0) % 360.0;
            if (solarTermCivilDay(year, lonDeg) == targetDay) {
                return SOLAR_TERMS[idx];
            }
        }
        return "";
    }

    private static long solarTermCivilDay(int year, double lonDeg) {
        double doy = ((lonDeg + 80.0) % 360.0) * 365.2422 / 360.0;
        double jde = julianDay(year, 1, 1) + doy;
        for (int i = 0; i < 8; i++) {
            double cur = sunApparentLonDeg(jde);
            double diff = ((lonDeg - cur + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
            jde += diff * 365.2422 / 360.0;
            if (Math.abs(diff) < 1e-6) break;
        }
        double jdCst = jde - deltaTSeconds(year) / 86400.0 + 8.0 / 24.0;
        // JD 2440587.5 = 1970-01-01 00:00:00 (Unix day 0).
        return (long) Math.floor(jdCst - 2440587.5);
    }

    private static double sunApparentLonDeg(double jde) {
        double T = (jde - 2451545.0) / 36525.0;
        double L0 = mod360(280.46646 + 36000.76983 * T + 0.0003032 * T * T);
        double M = Math.toRadians(mod360(357.52911 + 35999.05029 * T - 0.0001537 * T * T));
        double C = (1.914602 - 0.004817 * T - 0.000014 * T * T) * Math.sin(M)
                + (0.019993 - 0.000101 * T) * Math.sin(2.0 * M)
                + 0.000289 * Math.sin(3.0 * M);
        double omega = Math.toRadians(125.04 - 1934.136 * T);
        return mod360(L0 + C - 0.00569 - 0.00478 * Math.sin(omega));
    }

    private static double deltaTSeconds(int y) {
        if (y < 1920) {
            double t = y - 1900;
            return -2.79 + 1.494119 * t - 0.0598939 * t * t + 0.0061966 * t * t * t - 0.000197 * t * t * t * t;
        }
        if (y < 1941) {
            double t = y - 1920;
            return 21.20 + 0.84493 * t - 0.076100 * t * t + 0.0020936 * t * t * t;
        }
        if (y < 1961) {
            double t = y - 1950;
            return 29.07 + 0.407 * t - t * t / 233.0 + t * t * t / 2547.0;
        }
        if (y < 1986) {
            double t = y - 1975;
            return 45.45 + 1.067 * t - t * t / 260.0 - t * t * t / 718.0;
        }
        if (y < 2005) {
            double t = y - 2000;
            return 63.86 + 0.3345 * t - 0.060374 * t * t + 0.0017275 * t * t * t
                    + 0.000651814 * t * t * t * t + 0.00002373599 * t * t * t * t * t;
        }
        if (y <= 2050) {
            double t = y - 2000;
            return 62.92 + 0.32217 * t + 0.005589 * t * t;
        }
        double t = (y - 1820) / 100.0;
        return -20.0 + 32.0 * t * t - 0.5628 * (2150 - y);
    }

    private static double julianDay(int y, int m, int d) {
        if (m <= 2) { y -= 1; m += 12; }
        int a = y / 100;
        int b = 2 - a + a / 4;
        return Math.floor(365.25 * (y + 4716)) + Math.floor(30.6001 * (m + 1)) + d + b - 1524.5;
    }

    private static double mod360(double deg) {
        double r = deg % 360.0;
        return r < 0.0 ? r + 360.0 : r;
    }

    private static int solarMonthDays(int y, int m) {
        if (m == 2) {
            boolean leap = (y % 4 == 0 && y % 100 != 0) || (y % 400 == 0);
            return leap ? 29 : 28;
        }
        if (m == 4 || m == 6 || m == 9 || m == 11) return 30;
        return 31;
    }

    // Howard Hinnant civil-to-epoch-day algorithm (days since 1970-01-01, DST-free).
    private static long daysFromCivil(int y, int m, int d) {
        long yy = y - (m <= 2 ? 1 : 0);
        long era = (yy >= 0 ? yy : yy - 399) / 400;
        long yoe = yy - era * 400;
        long mm = m + (m > 2 ? -3 : 9);
        long doy = (153 * mm + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }
}
