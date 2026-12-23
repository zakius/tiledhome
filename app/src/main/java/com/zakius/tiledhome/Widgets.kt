package com.zakius.tiledhome

import android.Manifest
import android.app.AlarmManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAccessor
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * A tile that shows something instead of opening an app. To make one, extend this and add it to [Widgets.all].
 *
 * A widget has no timer. The launcher draws it when its page comes into view, and again after any broadcast in
 * [redrawOn], which it listens to only while the home screen is showing.
 *
 * Most widgets hold no state either. One that shows something slow to read keeps what [load] read last.
 */
abstract class Widget(val id: String, val title: Int, val w: Int, val h: Int) {
    /** Actions of the broadcasts after which the tile is out of date. */
    open val redrawOn: List<String> = emptyList()

    /** The permission without which the tile has nothing to show. The launcher asks for it. */
    open val permission: String? = null

    /** The content that [load] reads. */
    open val source: Uri? = null

    /**
     * Reads what [draw] needs but can't wait for, and returns whether it has changed. Called in the background when the
     * home screen appears and when [source] changes, but only with the [permission].
     */
    open fun load(context: Context): Boolean = false

    fun isAllowed(context: Context) =
        permission?.let { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } ?: true

    /**
     * Draws the tile into [width] by [height] pixels, on a grid with cells of [cell] pixels. [paint] is set up for the
     * tile's text color.
     */
    abstract fun draw(context: Context, canvas: Canvas, width: Float, height: Float, cell: Float, paint: TextPaint)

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
    val all = listOf(ClockWidget, TimeWidget, CalendarWidget, MonthWidget, BatteryWidget)

    operator fun get(id: String?) = all.find { it.id == id }
}

/** [time] with the parts named in [skeleton], in the order the user's language has them. */
private fun format(time: TemporalAccessor, skeleton: String): String {
    val locale = Locale.getDefault()
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(time)
}

private fun today() = format(LocalDate.now(), "EEEEdMMMM")

/** The time, with the weekday unless it is today. */
private fun shortTime(context: Context, instant: Instant): String {
    val time = instant.atZone(ZoneId.systemDefault())
    val hours = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
    return format(time, if (time.toLocalDate() == LocalDate.now()) hours else "EEE$hours")
}

private val dayChanges = listOf(Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)

val ClockWidget = Clock("clock", R.string.widget_clock, 4, 2, withDate = true)
val TimeWidget = Clock("time", R.string.widget_time, 4, 2, withDate = false)

class Clock(id: String, title: Int, w: Int, h: Int, private val withDate: Boolean) : Widget(id, title, w, h) {
    override val redrawOn = dayChanges + Intent.ACTION_TIME_TICK + AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED

    override fun draw(context: Context, canvas: Canvas, width: Float, height: Float, cell: Float, paint: TextPaint) {
        val locale = Locale.getDefault()
        val time = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
        paint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        val timeBottom = height * if (withDate) 0.64f else 0.82f
        canvas.fit(LocalTime.now().format(DateTimeFormatter.ofPattern(time, locale)), 0f, 0f, width, timeBottom, paint)
        paint.typeface = Typeface.DEFAULT
        if (withDate) canvas.fit(today(), width * 0.05f, timeBottom, width * 0.95f, height * 0.82f, paint)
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
        return shortTime(context, Instant.ofEpochMilli(alarm.triggerTime))
    }

    override fun describe(context: Context): String {
        val time = DateFormat.getTimeFormat(context).format(Date())
        val now = if (withDate) "$time, ${today()}" else time
        return alarm(context)?.let { context.getString(R.string.clock_spoken, now, it) } ?: now
    }

    override fun open(context: Context) = Intent(AlarmClock.ACTION_SHOW_ALARMS)
}

object BatteryWidget : Widget("battery", R.string.widget_battery, 1, 1) {
    override val redrawOn = listOf(Intent.ACTION_BATTERY_CHANGED)

    override fun draw(context: Context, canvas: Canvas, width: Float, height: Float, cell: Float, paint: TextPaint) {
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

private fun calendarApp(): Intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)

object MonthWidget : Widget("month", R.string.widget_month, 4, 3) {
    override val redrawOn = dayChanges

    override fun draw(context: Context, canvas: Canvas, width: Float, height: Float, cell: Float, paint: TextPaint) {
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

    override fun open(context: Context) = calendarApp()
}

/** Today's date beside the next events, as many as fit. */
object CalendarWidget : Widget("calendar", R.string.widget_calendar, 4, 2) {
    override val redrawOn = dayChanges + Intent.ACTION_TIME_TICK
    override val permission = Manifest.permission.READ_CALENDAR
    override val source: Uri = CalendarContract.CONTENT_URI

    /** Null until they have been read. */
    @Volatile private var events: List<Event>? = null

    override fun load(context: Context): Boolean {
        val now = System.currentTimeMillis()
        // A day more on both sides, because whole days are stored in UTC.
        val uri = Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uri, now - TimeUnit.DAYS.toMillis(1))
        ContentUris.appendId(uri, now + TimeUnit.DAYS.toMillis(DAYS + 1L))
        val columns = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.DISPLAY_COLOR)
        val shown = "${Instances.VISIBLE} = 1" +
            " AND ${Instances.SELF_ATTENDEE_STATUS} != ${CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED}" +
            " AND ifnull(${Instances.STATUS}, 0) != ${Instances.STATUS_CANCELED}"
        val found = mutableListOf<Event>()
        context.contentResolver.query(uri.build(), columns, shown, null, null)?.use { row ->
            while (row.moveToNext()) {
                val title = row.getString(0).orEmpty().replace('\n', ' ').trim()
                found += Event(title, row.getLong(1), row.getLong(2), row.getInt(3) != 0, row.getInt(4))
            }
        }
        if (found == events) return false
        events = found
        return true
    }

    private fun upcoming(): List<Event> {
        val zone = ZoneId.systemDefault()
        val last = LocalDate.now().plusDays(DAYS.toLong())
        return Agenda.upcoming(events.orEmpty(), Instant.now(), zone).filter { it.day(LocalDate.now(), zone) < last }
    }

    private fun whenIs(context: Context, event: Event): String {
        val zone = ZoneId.systemDefault()
        if (event.wholeDays) {
            val day = event.day(LocalDate.now(), zone)
            return if (day == LocalDate.now()) context.getString(R.string.today) else format(day, "EEEE")
        }
        if (event.begins(zone) > Instant.now()) return shortTime(context, event.begins(zone))
        return context.getString(R.string.until, shortTime(context, event.ends(zone)))
    }

    private fun titleOf(context: Context, event: Event) = event.title.ifEmpty { context.getString(R.string.no_event_title) }

    override fun draw(context: Context, canvas: Canvas, width: Float, height: Float, cell: Float, paint: TextPaint) {
        // The user's text size, but larger on the large cells of a tablet.
        val sp = maxOf(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, context.resources.displayMetrics), cell / 90)
        // A tile too narrow for events shows only the date.
        val onlyDate = width < 100 * sp
        val side = if (onlyDate) width else minOf(height, width / 3)
        val top = (height - minOf(height, side)) / 2
        val bottom = height - top
        val split = top + (bottom - top) * 0.36f
        canvas.fit(format(LocalDate.now(), "EEE"), side * 0.15f, top + (bottom - top) * 0.1f, side * 0.85f, split, paint)
        paint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        canvas.fit("${LocalDate.now().dayOfMonth}", side * 0.1f, split, side * 0.9f, bottom, paint)
        paint.typeface = Typeface.DEFAULT
        if (onlyDate) return

        val left = side + 4 * sp
        val room = width - left - 8 * sp
        paint.textAlign = Paint.Align.LEFT
        if (!isAllowed(context)) return drawNote(canvas, context.getString(R.string.allow_calendar), left, room, height, sp, paint)
        if (events == null) return
        val rowHeight = 36 * sp
        val rows = upcoming().take((height / rowHeight).toInt().coerceAtLeast(1))
        if (rows.isEmpty()) return drawNote(canvas, context.getString(R.string.no_events), left, room, height, sp, paint)

        val color = paint.color
        var y = (height - rows.size * rowHeight) / 2
        for (event in rows) {
            paint.color = event.color or 0xFF000000.toInt()
            canvas.drawRect(left, y + 4 * sp, left + 3 * sp, y + rowHeight - 4 * sp, paint)
            paint.color = color
            val textLeft = left + 9 * sp
            drawLine(canvas, titleOf(context, event), textLeft, y + 15 * sp, room - 9 * sp, 14 * sp, paint)
            paint.alpha = 200
            drawLine(canvas, whenIs(context, event), textLeft, y + 30 * sp, room - 9 * sp, 12 * sp, paint)
            paint.color = color
            y += rowHeight
        }
    }

    private fun drawNote(canvas: Canvas, text: String, left: Float, room: Float, height: Float, sp: Float, paint: TextPaint) =
        drawLine(canvas, text, left, height / 2 + 5 * sp, room, 14 * sp, paint)

    private fun drawLine(canvas: Canvas, text: String, x: Float, baseline: Float, room: Float, size: Float, paint: TextPaint) {
        paint.textSize = size
        val fitting = TextUtils.ellipsize(text, paint, room, TextUtils.TruncateAt.END)
        canvas.drawText(fitting, 0, fitting.length, x, baseline, paint)
    }

    override fun describe(context: Context): String {
        val spoken = when {
            !isAllowed(context) -> listOf(context.getString(R.string.allow_calendar))
            else -> upcoming().take(3).map { "${titleOf(context, it)}, ${whenIs(context, it)}" }
                .ifEmpty { listOf(context.getString(R.string.no_events)) }
        }
        return (listOf(context.getString(R.string.calendar_spoken, today())) + spoken).joinToString(". ")
    }

    override fun open(context: Context) = calendarApp()

    /** How far ahead it looks. Within a week, a weekday is enough to name a day. */
    private const val DAYS = 7
}
