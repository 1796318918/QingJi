package com.chimafok.todo.ui

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import com.chimafok.todo.data.BranchDraft
import java.time.*

@Composable
internal fun ClearableChip(label:String, clearLabel:String, clear:(()->Unit)?, open:()->Unit) {
    Row(Modifier.clip(CircleShape).background(Subtle).animateContentSize(bounce()),
        verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.tap(action=open).heightIn(min=48.dp)
            .padding(start=15.dp,end=if (clear==null) 15.dp else 6.dp),Alignment.Center) {
            Text(label,color=Color.White,fontSize=15.sp)
        }
        if (clear!=null) Box(Modifier.size(40.dp,48.dp).tap(action=clear),Alignment.Center) {
            Icon(Icons.Default.Close,clearLabel,Modifier.size(18.dp),Muted)
        }
    }
}

@Composable
internal fun NumberGrid(month:Boolean, mask:Int, toggle:(Int)->Unit) {
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(5.dp)) {
        repeat(if (month) 5 else 1) { r ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                repeat(7) { col ->
                    val index = r*7+col
                    val bit = 1 shl index
                    val selected = mask and bit != 0
                    val bg by animateColorAsState(if (selected) Lime else Subtle,label="repeat")
                    if (index>30) Spacer(Modifier.weight(1f))
                    else Box(Modifier.weight(1f).height(43.dp).clip(CircleShape).background(bg)
                        .tap { toggle(bit) },Alignment.Center) {
                        Text(if (month) (index+1).toString() else "一二三四五六日"[col].toString(),
                            color=if (selected) Ink else Color.White,fontSize=16.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun BranchFields(branches:List<BranchDraft>, longTerm:Boolean, day:LocalDate,
                          change:(List<BranchDraft>)->Unit) {
    var picking by remember { mutableIntStateOf(-1) }
    var calendar by remember { mutableIntStateOf(-1) }
    val keyboard = LocalSoftwareKeyboardController.current
    fun update(i:Int,next:BranchDraft) = change(branches.toMutableList().apply { set(i,next) })
    Column(Modifier.fillMaxWidth().animateContentSize(bounce()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        branches.forEachIndexed { i, child ->
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (i == branches.lastIndex) focus.requestFocus() }
            Column(Modifier.fillMaxWidth().clip(Soft).background(Ink.copy(.58f)).padding(start=14.dp,end=6.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    BasicTextField(child.title,{ if (it.length<=200) update(i,child.copy(title=it)) },
                        Modifier.weight(1f).focusRequester(focus).testTag("child-$i").padding(vertical=14.dp),
                        textStyle=TextStyle(color=Color.White,fontSize=17.sp),singleLine=true,cursorBrush=SolidColor(Lime),
                        decorationBox={ inner -> Box { if (child.title.isEmpty()) Text("子任务 ${i+1}",color=Muted); inner() } })
                    ClearableChip(child.time?.toString() ?: "不限时","清除子任务时间",
                        if (child.time==null) null else ({ update(i,child.copy(time=null)) })) {
                        keyboard?.hide()
                        picking=i
                    }
                    Box(Modifier.size(42.dp,48.dp).tap { change(branches.filterIndexed { n,_ -> n!=i }) },Alignment.Center) {
                        Icon(Icons.Default.Close,"移除子任务",Modifier.size(19.dp),Muted)
                    }
                }
                if (longTerm && child.time!=null) {
                    Pill("提醒日  "+shortDay(child.date ?: day)) { keyboard?.hide(); calendar=i }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        Pill("＋ 子任务") { change(branches + BranchDraft("")) }
    }
    branches.getOrNull(picking)?.let { child ->
        TodoTimePicker(child.time ?: LocalTime.now().plusHours(1).withSecond(0).withNano(0),
            { picking=-1 }) { update(picking,child.copy(time=it)); picking=-1 }
    }
    branches.getOrNull(calendar)?.let { child ->
        TodoDatePicker(child.date ?: day,{ calendar=-1 }) { update(calendar,child.copy(date=it)); calendar=-1 }
    }
}
