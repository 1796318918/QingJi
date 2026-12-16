package com.chimafok.todo.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.chimafok.todo.data.Weight
import com.patrykandpatrick.vico.compose.cartesian.*
import com.patrykandpatrick.vico.compose.cartesian.axis.*
import com.patrykandpatrick.vico.compose.cartesian.layer.*
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.common.component.*
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.core.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.core.cartesian.data.*
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.core.common.shape.CorneredShape
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.*

internal fun List<Weight>.window(today: LocalDate, days: Int): List<Weight> =
    filter { it.day <= today && (days == 0 || it.day > today.minusDays(days.toLong())) }

internal fun List<Weight>.weekAverage(today: LocalDate, previous: Boolean): Int? {
    val start = today.minusDays(today.dayOfWeek.value - 1L + if (previous) 7L else 0L)
    return filter { it.day >= start && it.day <= today && it.day < start.plusDays(7) }
        .takeIf { it.isNotEmpty() }?.map { it.tenths }?.average()?.roundToInt()
}

@Composable
internal fun Trends(weights: List<Weight>, today: LocalDate, record: (LocalDate) -> Unit, settings: () -> Unit) {
    var range by rememberSaveable { mutableIntStateOf(1) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val points = remember(weights, today, range) { weights.window(today, listOf(7, 30, 90, 365, 0)[range]) }
    val last = weights.lastOrNull()
    val change = if (points.size > 1) points.last().tenths - points.first().tenths else null
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(22.dp, 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Heading("体重", settings)
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Rolling(last?.let { kilograms(it.tenths) } ?: "—", size = 52)
                Text(" kg", fontSize = 22.sp, color = Muted)
                Spacer(Modifier.weight(1f))
                AnimatedContent(change, label = "delta") { difference ->
                    if (difference != null) Text(when {
                        difference > 0 -> "↑ "
                        difference < 0 -> "↓ "
                        else -> ""
                    } + kilograms(abs(difference)) + " kg", Modifier.background(Color(0xFF26301F), CircleShape)
                        .padding(horizontal = 13.dp, vertical = 7.dp), color = Lime, fontSize = 16.sp)
                }
            }
            if (last != null) Text(last.day.toString(), color = Muted, fontSize = 15.sp)
        }
        item {
            BoxWithConstraints(Modifier.fillMaxWidth().clip(CircleShape).background(Panel).padding(4.dp)) {
                val width = maxWidth / 5
                val offset by animateDpAsState(width * range, bounce(), label = "range")
                Box(Modifier.offset(x = offset).size(width, 46.dp).background(Lime, CircleShape))
                Row {
                    listOf("7天", "30天", "90天", "1年", "全部").forEachIndexed { i, label ->
                        val color by animateColorAsState(if (i == range) Ink else Color.White, label = "range label")
                        Box(Modifier.size(width, 46.dp).clip(CircleShape).tap { range = i }, Alignment.Center) {
                            Text(label, color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        item {
            Box(Modifier.fillMaxWidth().height(245.dp).clip(Soft).background(Panel).padding(16.dp), Alignment.Center) {
                if (points.isEmpty()) Pill(if (weights.isEmpty()) "记录第一次体重" else "这段时间暂无记录 · 补录") { record(today) }
                else WeightCurve(points)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(false, true).forEach { previous ->
                    Column(Modifier.weight(1f).background(Panel, Soft).padding(17.dp)) {
                        Text(if (previous) "上周均重" else "本周均重", color = Muted, fontSize = 15.sp)
                        Spacer(Modifier.height(7.dp))
                        Rolling(weights.weekAverage(today, previous)?.let { "${kilograms(it)} kg" } ?: "—", size = 21)
                    }
                }
            }
        }
        if (weights.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().clip(Soft).tap { expanded = !expanded }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("历史记录", fontSize = 18.sp, modifier = Modifier.weight(1f))
                    Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, "历史记录")
                }
            }
            if (expanded) items(weights.asReversed(), key = { it.day.toEpochDay() }) { point ->
                Row(Modifier.animateItem(placementSpec = bounce()).fillMaxWidth().clip(Soft).background(Panel)
                    .tap { record(point.day) }.padding(18.dp)) {
                    Text(point.day.toString(), Modifier.weight(1f), color = Muted)
                    Text("${kilograms(point.tenths)} kg", fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun WeightCurve(points: List<Weight>) {
    val producer = remember { CartesianChartModelProducer() }
    val dot = rememberShapeComponent(fill(Lime), CorneredShape.Pill)
    val line = LineCartesianLayer.rememberLine(
        fill = remember { LineCartesianLayer.LineFill.single(fill(Lime)) },
        areaFill = remember { LineCartesianLayer.AreaFill.single(fill(Lime.copy(alpha = .07f))) },
        pointProvider = remember(points.size) {
            if (points.size > 14) null else LineCartesianLayer.PointProvider.single(
                LineCartesianLayer.Point(dot, if (points.size == 1) 11f else 5f))
        },
        pointConnector = remember { LineCartesianLayer.PointConnector.cubic(.22f) })
    val limits = remember(points) {
        val low = points.minOf { it.tenths } / 100.0
        val high = points.maxOf { it.tenths } / 100.0
        val pad = max(.4, (high - low) * .12)
        val single = points.size == 1
        CartesianLayerRangeProvider.fixed(
            minX = if (single) points.first().day.toEpochDay() - 1.0 else null,
            maxX = if (single) points.last().day.toEpochDay() + 1.0 else null,
            minY = floor((low - pad) * 10) / 10, maxY = ceil((high + pad) * 10) / 10)
    }
    val formatter = remember(points) {
        val byDate = points.associateBy { it.day.toEpochDay() }
        DefaultCartesianMarker.ValueFormatter { _, targets ->
            byDate[targets.firstOrNull()?.x?.roundToLong()]?.let {
                "${it.day}   ${kilograms(it.tenths)} kg"
            }.orEmpty()
        }
    }
    val marker = rememberDefaultCartesianMarker(
        label = rememberTextComponent(color = Lime, textSize = 14.sp), valueFormatter = formatter,
        indicator = { dot }, indicatorSize = 10.dp, guideline = rememberAxisGuidelineComponent())
    val chart = rememberCartesianChart(
        rememberLineCartesianLayer(lineProvider = LineCartesianLayer.LineProvider.series(line), rangeProvider = limits),
        startAxis = VerticalAxis.rememberStart(line = null, tick = null,
            guideline = rememberAxisGuidelineComponent(fill = fill(Subtle)),
            label = rememberAxisLabelComponent(color = Muted, textSize = 14.sp)),
        marker = marker)
    LaunchedEffect(points) {
        producer.runTransaction {
            lineSeries { series(points.map { it.day.toEpochDay() }, points.map { it.tenths / 100.0 }) }
        }
    }
    Column {
        CartesianChartHost(chart, producer, Modifier.weight(1f).fillMaxWidth(),
            scrollState = rememberVicoScrollState(scrollEnabled = false), consumeMoveEvents = true,
            animationSpec = tween(350))
        val format = DateTimeFormatter.ofPattern(if (points.first().day.year == points.last().day.year) "MM/dd" else "yy/MM/dd")
        Row(Modifier.fillMaxWidth().padding(start = 36.dp, top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().day.format(format), fontSize = 14.sp, color = Muted)
            if (points.size > 1) Text(points.last().day.format(format), fontSize = 14.sp, color = Muted)
        }
    }
}
