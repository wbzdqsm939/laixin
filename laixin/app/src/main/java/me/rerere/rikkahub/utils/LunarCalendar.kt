/*
 * 来信（OrangeChat fork）
 * 农历换算：1900-2099 年数据表，算法与 lunardate / lunar（Fung F. Lee, Ricky Yeung）一致。
 */

package me.rerere.rikkahub.utils

import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class LunarDateInfo(
    val year: Int,
    val month: Int,
    val day: Int,
    val isLeapMonth: Boolean,
)

/** 公历转农历（仅支持 1900-01-31 至 2099 年）。 */
object LunarCalendar {
    private const val BASE_YEAR = 1900
    private val BASE_DATE: LocalDate = LocalDate.of(1900, 1, 31)
    private val YEAR_INFOS: IntArray = intArrayOf(
            19416, 19168, 42352, 21717, 53856, 55632, 91476, 22176, 39632, 21970,
            19168, 42422, 42192, 53840, 119381, 46400, 54944, 44450, 38320, 84343,
            18800, 42160, 46261, 27216, 27968, 109396, 11104, 38256, 21234, 18800,
            25958, 54432, 59984, 92821, 23248, 11104, 100067, 37600, 116951, 51536,
            54432, 120998, 46416, 22176, 107956, 9680, 37584, 53938, 43344, 46423,
            27808, 46416, 86869, 19872, 42416, 83315, 21168, 43432, 59728, 27296,
            44710, 43856, 19296, 43748, 42352, 21088, 62051, 55632, 23383, 22176,
            38608, 19925, 19152, 42192, 54484, 53840, 54616, 46400, 46752, 103846,
            38320, 18864, 43380, 42160, 45690, 27216, 27968, 44870, 43872, 38256,
            19189, 18800, 25776, 29859, 59984, 27480, 23232, 43872, 38613, 37600,
            51552, 55636, 54432, 55888, 30034, 22176, 43959, 9680, 37584, 51893,
            43344, 46240, 47780, 44368, 21977, 19360, 42416, 86390, 21168, 43312,
            31060, 27296, 44368, 23378, 19296, 42726, 42208, 53856, 60005, 54576,
            23200, 30371, 38608, 19195, 19152, 42192, 118966, 53840, 54560, 56645,
            46496, 22224, 21938, 18864, 42359, 42160, 43600, 111189, 27936, 44448,
            84835, 37744, 18936, 18800, 25776, 92326, 59984, 27296, 108228, 43744,
            37600, 53987, 51552, 54615, 54432, 55888, 23893, 22176, 42704, 21972,
            21200, 43448, 43344, 46240, 46758, 44368, 21920, 43940, 42416, 21168,
            45683, 26928, 29495, 27296, 44368, 84821, 19296, 42352, 21732, 53600,
            59752, 54560, 55968, 92838, 22224, 19168, 43476, 41680, 53584, 62034
    )

    private fun yearInfo(year: Int): Int = YEAR_INFOS[year - BASE_YEAR]

    fun leapMonth(year: Int): Int = yearInfo(year) and 0xf

    fun leapDays(year: Int): Int = when {
        leapMonth(year) == 0 -> 0
        (yearInfo(year) and 0x10000) != 0 -> 30
        else -> 29
    }

    fun monthDays(year: Int, month: Int): Int =
        if ((yearInfo(year) and (0x10000 shr month)) != 0) 30 else 29

    fun yearDays(year: Int): Int {
        var sum = 348
        var bit = 0x8000
        while (bit > 0x8) {
            if ((yearInfo(year) and bit) != 0) sum += 1
            bit = bit shr 1
        }
        return sum + leapDays(year)
    }

    fun solarToLunar(date: LocalDate): LunarDateInfo? {
        val offset = ChronoUnit.DAYS.between(BASE_DATE, date).toInt()
        if (offset < 0) return null
        var days = offset
        var year = BASE_YEAR
        while (year < BASE_YEAR + YEAR_INFOS.size) {
            val yd = yearDays(year)
            if (days < yd) break
            days -= yd
            year += 1
        }
        if (year >= BASE_YEAR + YEAR_INFOS.size) return null

        val leap = leapMonth(year)
        var month = 1
        var isLeap = false
        while (true) {
            val md = if (isLeap) leapDays(year) else monthDays(year, month)
            if (days < md) break
            days -= md
            if (!isLeap && leap == month) {
                isLeap = true
            } else {
                isLeap = false
                month += 1
                if (month > 12) return null
            }
        }
        return LunarDateInfo(year = year, month = month, day = days + 1, isLeapMonth = isLeap)
    }

    /** 农历某月的天数，用于判断除夕（腊月最后一天）。 */
    fun lunarMonthDays(year: Int, month: Int): Int = monthDays(year, month)

    private val LUNAR_MONTH_NAMES = arrayOf(
        "正月", "二月", "三月", "四月", "五月", "六月",
        "七月", "八月", "九月", "十月", "冬月", "腊月",
    )

    private val LUNAR_DAY_NAMES = arrayOf(
        "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十",
    )

    /** 公历日期的农历中文显示，例如「农历2026年冬月十五」；超出 1900-2099 支持范围返回 null。 */
    fun formatLunarChinese(date: LocalDate): String? {
        val info = solarToLunar(date) ?: return null
        val leapPrefix = if (info.isLeapMonth) "闰" else ""
        val monthName = LUNAR_MONTH_NAMES[info.month - 1]
        val dayName = LUNAR_DAY_NAMES[info.day - 1]
        return "农历" + info.year + "年" + leapPrefix + monthName + dayName
    }
}
