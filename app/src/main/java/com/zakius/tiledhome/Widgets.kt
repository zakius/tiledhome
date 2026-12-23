package com.zakius.tiledhome

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.BatteryManager
import android.provider.AlarmClock
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale

/**
 * A tile that shows something instead of opening an app. To make one, extend this and add it to [Widgets.all].
 *
 * A widget only draws: it holds no state and has no timer. The launcher draws it when its page comes into view, and
 * again after any broadcast in [redrawOn], which it listens to only while the home screen is showing.
 */
abstract class Widget(val id: String, val title: Int, val w: Int, val h: Int) {
    /** Actions of the broadcasts after which the tile is out of date. */
    open val redrawOn: List<String> = emptyList()

    /** Draws the tile into [width] by [height] pixels. [paint] is set up for the tile's text color. */
    abstract fun draw(context: Context, canvas: Canvas, width: Float, height: Float, paint: Paint)

    /** What a screen reader says for the tile. */
    abstract fun describe(context: Context): String

    /** What a tap opens. */
    open fun open(context: Context): Intent? = null

    /** Draws [text] in the middle of a box, as large as fits. */
    protected fun Canvas.fit(text: String, left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 100f
        val metrics = paint.fontMetrics
        val high = metrics.descent - metrics.ascent
        paint.textSize = 100f * minOf((bottom - top) / high, (right - left) / paint.measureText(text))
        val sized = paint.fontMetrics
        drawText(text, (left + right) / 2, (top + bottom - sized.ascent - sized.descent) / 2, paint)
    }
}

object Widgets {
    val all = listOf(ClockWidget, BatteryWidget, MonthWidget)

    operator fun get(id: String?) = all.find { it.id == id }
}

private fun today(): String {
    val locale = Locale.getDefault()
    return LocalDate.now().format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale))
}

private val dayChanges = listOf(Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)

object ClockWidget : Widget("clock", R.string.widget_clock, 4, 2) {
    override val redrawOn = dayChanges + Intent.ACTION_TIME_TICK + AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED

    override fun draw(context: Context, canvas: Canvas, width: Float, height: Float, paint: Paint) {
        val locale = Locale.getDefault()
        val time = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
        paint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        canvas.fit(LocalTime.now().format(DateTimeFormatter.ofPattern(time, locale)), 0f, 0f, width, height * 0.64f, paint)
        paint.typeface = Typeface.DEFAULT
        canvas.fit(today(), width * 0.05f, height * 0.64f, width * 0.95f, height * 0.82f, paint)
        drawAlarm(context, canvas, width, height * 0.82f, height * 0.98f, paint)
    }

    /** The next alarm. Its line stays empty without one, so that the rest never moves. */
    private fun drawAlarm(context: Context, canvas: Canvas, width: Float, top: Float, bottom: Float, paint: Paint) {
        val alarm = alarm(context) ?: return
        val size = bottom - top
        canvas.fit(alarm, width * 0.05f + size, top, width * 0.95f, bottom, paint)

        // A small clock in front of the time.
        val x = width / 2 - paint.measureText(alarm) / 2 - size * 0.05f
        val y = (top + bottom) / 2
        val radius = size * 0.28f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = size * 0.08f
        canvas.drawCircle(x, y, radius, paint)
        canvas.drawLine(x, y, x, y - radius * 0.6f, paint)
        canvas.drawLine(x, y, x + radius * 0.5f, y, paint)
        paint.style = Paint.Style.FILL
    }

    private fun alarm(context: Context): String? {
        val alarm = context.getSystemService(AlarmManager::class.java).nextAlarmClock ?: return null
        val time = Instant.ofEpochMilli(alarm.triggerTime).atZone(ZoneId.systemDefault())
        val hours = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
        val skeleton = if (time.toLocalDate() == LocalDate.now()) hours else "EEE$hours"
        return time.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)))
    }

    override fun describe(context: Context): String {
        val now = "${DateFormat.getTimeFormat(context).format(Date())}, ${today()}"
        return alarm(context)?.let { context.getString(R.string.clock_spoken, now, it) } ?: now
    }

    override fun open(context: Context) = Intent(AlarmClock.ACTION_SHOW_ALARMS)
}

object BatteryWidget : Widget("battery", R.string.widget_battery, 1, 1) {
    override val redrawOn = listOf(Intent.ACTION_BATTERY_CHANGED)

    override fun draw(context: Context, canvas: Canvas, width: Float, height: Float, paint: Paint) {
        val battery = battery(context) ?: return
        val percent = percent(battery)
        val charging = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0

        val stroke = minOf(width, height) * 0.06f
        val radius = minOf(width, height) * 0.36f
        val x = width / 2
        val y = height / 2
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        val color = paint.color
        paint.alpha = 60
        canvas.drawCircle(x, y, radius, paint)
        paint.color = when {
            charging -> 0xFF7BD88F.toInt()
            percent <= 15 -> 0xFFFF6B5E.toInt()
            else -> color
        }
        canvas.drawArc(x - radius, y - radius, x + radius, y + radius, -90f, percent * 3.6f, false, paint)
        paint.color = color
        paint.style = Paint.Style.FILL
        val inside = radius * 0.72f
        canvas.fit("$percent", x - inside, y - inside, x + inside, y + inside, paint)
    }

    /** Android keeps the last battery broadcast, so asking for it needs no receiver. */
    private fun battery(context: Context) = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    private fun percent(battery: Intent) =
        battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)

    override fun describe(context: Context) = context.getString(R.string.battery_spoken, battery(context)?.let(::percent) ?: 0)

    override fun open(context: Context) = Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
}

object MonthWidget : Widget("month", R.string.widget_month, 4, 3) {
    override val redrawOn = dayChanges

    override fun draw(context: Context, canvas: Canvas, width: Float, height: Float, paint: Paint) {
        val locale = Locale.getDefault()
        val today = LocalDate.now()
        val first = today.withDayOfMonth(1)
        val firstWeekday = WeekFields.of(locale).firstDayOfWeek
        val skipped = (first.dayOfWeek.value - firstWeekday.value + 7) % 7
        val weeks = (skipped + first.lengthOfMonth() + 6) / 7
        val cellWidth = width / 7
        val cellHeight = height / (weeks + 1)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = minOf(cellHeight * 0.62f, cellWidth * 0.5f)
        val metrics = paint.fontMetrics
        val baseline = (cellHeight - metrics.ascent - metrics.descent) / 2
        val color = paint.color

        paint.alpha = 160
        for (i in 0..6) {
            val name = firstWeekday.plus(i.toLong()).getDisplayName(TextStyle.NARROW_STANDALONE, locale)
            canvas.drawText(name, cellWidth * (i + 0.5f), baseline, paint)
        }
        paint.color = color
        for (day in 1..first.lengthOfMonth()) {
            val cell = skipped + day - 1
            val x = cellWidth * (cell % 7 + 0.5f)
            val top = cellHeight * (cell / 7 + 1)
            if (day == today.dayOfMonth) {
                canvas.drawCircle(x, top + cellHeight / 2, minOf(cellWidth, cellHeight) * 0.48f, paint)
                paint.clearShadowLayer()
                paint.color = 0xFF202020.toInt()
                canvas.drawText("$day", x, top + baseline, paint)
                paint.color = color
                GridPage.shade(paint, paint.textSize)
            } else {
                canvas.drawText("$day", x, top + baseline, paint)
            }
        }
    }

    override fun describe(context: Context) = context.getString(R.string.month_spoken, today())

    override fun open(context: Context): Intent =
        Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
}
