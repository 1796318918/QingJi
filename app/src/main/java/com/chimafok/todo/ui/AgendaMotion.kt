package com.chimafok.todo.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.time.LocalDate
import kotlin.math.*

internal val Citrus get() = Brush.linearGradient(listOf(lerp(Lime,Color.White,.14f), Lime, lerp(Lime,Color.Black,.09f)))
internal val Rim get() = Brush.linearGradient(listOf(PaperText.copy(alpha=.14f),PaperText.copy(alpha=.025f)))

@Composable
internal fun WeekRail(today:LocalDate, day:LocalDate, select:(LocalDate)->Unit) {
    val monday = day.minusDays(day.dayOfWeek.value-1L)
    BoxWithConstraints(Modifier.fillMaxWidth().height(76.dp)) {
        val gap = 5.dp
        val width = (maxWidth - gap*6)/7
        val target = (width+gap)*(day.dayOfWeek.value-1)
        val left by animateDpAsState(target, spring(.74f,540f),label="selected date")
        Row(horizontalArrangement=Arrangement.spacedBy(gap)) {
            repeat(7) { Box(Modifier.width(width).fillMaxHeight().background(Panel,CircleShape)) }
        }
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(left.roundToPx(),0) }
            .width(width).fillMaxHeight().shadow(7.dp,CircleShape,ambientColor=Lime,spotColor=Lime)
            .background(Citrus,CircleShape).border(1.dp,Rim,CircleShape))
        Row(horizontalArrangement=Arrangement.spacedBy(gap)) {
            repeat(7) { i ->
                val date = monday.plusDays(i.toLong())
                val selected = date == day
                val weekday by animateColorAsState(if (selected) Ink else Muted,tween(145),label="weekday")
                val digit by animateColorAsState(if (selected) Ink else if(date==today) Lime else PaperText,
                    tween(145),label="date")
                val scale by animateFloatAsState(if (selected) 1.10f else 1f,spring(.54f,540f),label="digit")
                Column(Modifier.width(width).fillMaxHeight().clip(CircleShape).tap { select(date) },
                    verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                    Text("一二三四五六日"[i].toString(),color=weekday,fontSize=14.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(date.dayOfMonth.toString(),Modifier.scale(scale),color=digit,
                        fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                }
            }
        }
    }
}

/** One short burst per tap, never a looping effect on idle rows. */
@Composable
internal fun CompletionMark(checked:Boolean, checking:Boolean, weight:Boolean) {
    val scale by animateFloatAsState(if (checked) 1.12f else 1f,spring(.44f,760f),label="check")
    val fill by animateFloatAsState(if (checked) 1f else 0f,tween(120),label="fill")
    val mark by animateFloatAsState(if (checked) 1f else 0f,tween(140),label="tick")
    val burst by animateFloatAsState(if (checking) 1f else 0f,tween(260),label="burst")
    val ring by animateColorAsState(if (weight || checked) Lime else Muted,label="rim")
    Box(Modifier.size(50.dp),contentAlignment=Alignment.Center) {
        if (checking) Canvas(Modifier.matchParentSize()) {
            val r = (13+10*burst).dp.toPx()
            repeat(8) { i ->
                val a = (PI*i/4).toFloat()
                drawCircle(Lime, (2f*(1f-burst)).dp.toPx(), center+Offset(cos(a),sin(a))*r)
            }
        }
        Box(Modifier.size(23.dp).scale(scale).background(Lime.copy(alpha=fill),CircleShape)
            .border(1.8.dp,ring,CircleShape),contentAlignment=Alignment.Center) {
            if (weight && !checked) Canvas(Modifier.size(15.dp)) {
                drawArc(Lime,210f,120f,false,style=Stroke(1.5.dp.toPx(),cap=StrokeCap.Round))
                drawLine(Lime,center+Offset(0f,2.dp.toPx()),center+Offset(2.dp.toPx(),-2.dp.toPx()),
                    1.7.dp.toPx(),StrokeCap.Round)
            }
            Icon(Icons.Default.Check,null,Modifier.size(18.dp).drawWithContent {
                clipRect(right=size.width*mark) { this@drawWithContent.drawContent() }
            },Ink)
        }
    }
}

@Composable
internal fun ProgressTrack(fraction:Float, modifier:Modifier) {
    val value by animateFloatAsState(fraction,spring(.77f,410f),label="completion")
    Box(modifier.height(7.dp).clip(CircleShape).background(Subtle)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(value.coerceIn(0f,1f))
            .background(Brush.horizontalGradient(listOf(tone(0xFF80DE7A,0xFF609A4E),Lime,tone(0xFFE4FFB4,0xFF548952))),CircleShape))
    }
}
