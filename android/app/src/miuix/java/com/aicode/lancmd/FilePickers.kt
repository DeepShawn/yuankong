package com.aicode.lancmd

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.squircle.rememberSquircleShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Calendar
import kotlin.math.roundToInt

@Composable
private fun WheelRow(content: @Composable RowScope.() -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.fillMaxWidth().height(40.dp),
                shape = rememberSquircleShape(RoundedCornerShape(12.dp)),
                color = MiuixTheme.colorScheme.surfaceContainerHigh
            ) {}
            Row(Modifier.fillMaxWidth(), content = content)
        }
    }
    Note("上下滑动每一列来选择数值")
}

@Composable
private fun RowScope.Wheel(
    name: String, value: Int, range: IntRange, weight: Float = 1f,
    label: (Int) -> String = { it.toString().padStart(2, '0') }, change: (Int) -> Unit
) {
    NumberPicker(
        value = value, onValueChange = change, range = range, label = label,
        modifier = Modifier.weight(weight).semantics {
            contentDescription = name
            stateDescription = label(value)
            progressBarRangeInfo = ProgressBarRangeInfo(
                value.toFloat(), range.first.toFloat()..range.last.toFloat(), (range.last - range.first - 1).coerceAtLeast(0)
            )
            setProgress { next ->
                val target = next.roundToInt().coerceIn(range)
                if (target != value) change(target)
                target != value
            }
        },
        textStyle = MiuixTheme.textStyles.headline1, visibleItemCount = 5, itemHeight = 42.dp
    )
}

internal fun Context.pickFileDate(current: Calendar, select: (Calendar) -> Unit) {
    // Derive the local first/last *day* from the same instants used by the file editor.
    fun at(time: Long) = (current.clone() as Calendar).apply { timeInMillis = time }
    val first = at(FILE_TIME_RANGE.first)
    val last = at(FILE_TIME_RANGE.last)
    val initial = at(current.timeInMillis.coerceIn(FILE_TIME_RANGE))
    var year by mutableIntStateOf(initial[Calendar.YEAR])
    var month by mutableIntStateOf(initial[Calendar.MONTH] + 1)
    var day by mutableIntStateOf(initial[Calendar.DAY_OF_MONTH])
    fun months(): IntRange {
        val from = if (year == first[Calendar.YEAR]) first[Calendar.MONTH] + 1 else 1
        val to = if (year == last[Calendar.YEAR]) last[Calendar.MONTH] + 1 else 12
        return from..to
    }
    fun days(): IntRange {
        fun sameMonth(date: Calendar) = year == date[Calendar.YEAR] && month == date[Calendar.MONTH] + 1
        val from = if (sameMonth(first)) first[Calendar.DAY_OF_MONTH] else 1
        val to = if (sameMonth(last)) last[Calendar.DAY_OF_MONTH] else {
            at(initial.timeInMillis).apply { set(year, month - 1, 1) }.getActualMaximum(Calendar.DAY_OF_MONTH)
        }
        return from..to
    }
    WorkspaceDialog.Builder(this).setTitle("选择日期").setContent {
        WheelRow {
            Wheel("年", year, first[Calendar.YEAR]..last[Calendar.YEAR], 1.4f, { "${it}年" }) {
                year = it
                month = month.coerceIn(months())
                day = day.coerceIn(days())
            }
            Wheel("月", month, months(), label = { "${it}月" }) {
                month = it
                day = day.coerceIn(days())
            }
            Wheel("日", day, days(), label = { "${it}日" }) { day = it }
        }
    }.setNegativeButton("取消", null).setPositiveButton("确定") { _, _ ->
        current.set(year, month - 1, day.coerceIn(days()))
        select(current)
    }.show()
}

internal fun Context.pickFileTime(current: Calendar, select: (Calendar) -> Unit) {
    val use24 = DateFormat.is24HourFormat(this)
    var hour by mutableIntStateOf(current[Calendar.HOUR_OF_DAY])
    var minute by mutableIntStateOf(current[Calendar.MINUTE])
    WorkspaceDialog.Builder(this).setTitle("选择时间").setContent {
        WheelRow {
            if (use24) Wheel("时", hour, 0..23, label = { "${it}时" }) { hour = it }
            else {
                Wheel("午别", hour / 12, 0..1, label = { if (it == 0) "上午" else "下午" }) {
                    hour = hour % 12 + it * 12
                }
                Wheel("时", (hour + 11) % 12 + 1, 1..12, label = { "${it}时" }) {
                    hour = hour / 12 * 12 + it % 12
                }
            }
            Wheel("分", minute, 0..59, label = { "${it}分" }) { minute = it }
        }
    }.setNegativeButton("取消", null).setPositiveButton("确定") { _, _ ->
        current.set(Calendar.HOUR_OF_DAY, hour)
        current.set(Calendar.MINUTE, minute)
        select(current)
    }.show()
}
