package com.chimafok.todo.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.chimafok.todo.data.Entry
import com.chimafok.todo.data.Weight
import java.io.File
import java.io.OutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*
import kotlinx.coroutines.*

/** Render just the fields in this value. Excluded metadata never enters the bitmap. */
internal data class ReportCard(
    val days:List<LocalDate>,val completed:List<Int>,val focused:List<Int>,
    val titles:List<String>,val weight:String?,val accent:Int,val ink:Int,val text:Int,val muted:Int
) {
    fun render():Bitmap {
        val result=Bitmap.createBitmap(1080,1350,Bitmap.Config.ARGB_8888)
        val c=Canvas(result)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        val regular=Typeface.create("sans-serif",Typeface.NORMAL)
        val medium=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        fun label(value:String,x:Float,y:Float,size:Float,color:Int,bold:Boolean=false,limit:Float=930f) {
            paint.reset();paint.isAntiAlias=true;paint.color=color
            paint.typeface=if(bold) medium else regular
            paint.textSize=size
            val trimmed=value.replace('\n',' ')
            val count=paint.breakText(trimmed,true,limit-30f,null)
            c.drawText(if(count<trimmed.length) trimmed.take(count)+"…" else trimmed,x,y,paint)
        }
        c.drawColor(ink)
        val weekly=days.size>1
        val formatter=DateTimeFormatter.ofPattern("MM.dd",Locale.ROOT)
        val date=days.first().year.toString()+"  /  "+days.first().format(formatter)+
            if(weekly)"  —  "+days.last().format(formatter) else ""
        label("轻记     /     "+if(weekly)"一周回顾" else "每日回顾",72f,100f,39f,text,true)
        label(date,72f,170f,36f,muted)
        for(k in 0..2) {
            paint.style=Paint.Style.STROKE;paint.color=accent;paint.strokeWidth=6f
            c.drawCircle(918f+(k-1)*33,124f-(if(k==1) 54 else 0),37f,paint)
        }
        label(completed.sum().toString(),68f,376f,148f,text,true,439f)
        label("完成任务",74f,451f,36f,muted)
        label(focused.sum().toString(),532f,376f,148f,accent,true,476f)
        label("专注分钟",540f,451f,36f,muted)
        val total=completed.sum()
        val intensity=focused.sum()
        val phase=total*.28f+intensity*.021f
        val curve=Path()
        paint.reset();paint.isAntiAlias=true;paint.style=Paint.Style.STROKE;paint.strokeWidth=2.8f
        paint.shader=LinearGradient(50f,600f,960f,870f,accent,text,Shader.TileMode.MIRROR)
        for(i in 0..52) {
            curve.rewind()
            val r=i/52f
            for(j in 0..240) {
                val x=j/240f
                val wave=sin(x*5.9f+phase+r*2f)*87f+sin(x*12f-r*5f)*18f
                val y=610f+175*r+wave
                if(j==0) curve.moveTo(0f,y) else curve.lineTo(x*1080,y)
            }
            paint.alpha=(95+145*r).toInt()
            c.drawPath(curve,paint)
        }
        val max=focused.maxOrNull()?.coerceAtLeast(1) ?: 1
        if(weekly) {
            for(i in days.indices) {
                val x=74f+i*136f
                paint.reset();paint.isAntiAlias=true;paint.color=muted;paint.alpha=65
                c.drawRoundRect(x,901f,x+110f,967f,12f,12f,paint)
                paint.color=accent
                if(focused[i]>0) c.drawRoundRect(x,967f-66f*focused[i]/max,x+110f,967f,12f,12f,paint)
                label("一二三四五六日"[i].toString(),x+39,1021f,32f,muted)
            }
        } else {
            label(if(total==0) "留给自己的时间" else "今日已完成",74f,978f,49f,accent,true)
        }
        val top=if(weekly) 1112f else 1073f
        for((i,title) in titles.take(2).withIndex()) label("✓   $title",74f,top+i*62,37f,text)
        if(titles.isEmpty()) label(if(weekly) "本周有 ${completed.count { it>0 }} 天完成了任务" else "记录生活，按自己的节奏。",74f,top,38f,text)
        label("Q I N G J I     /     0 2",74f,1280f,30f,muted,true)
        weight?.let { label(it,674f,1280f,35f,accent,true,342f) }
        return result
    }
}

@Composable
internal fun ReportPreview(anchor:LocalDate,weekly:Boolean,today:LocalDate,done:Map<LocalDate,List<Entry>>,
                           minutes:Map<LocalDate,Int>,weights:List<Weight>,close:()->Unit) {
    val context=LocalContext.current
    val days=periodAt(anchor,if(weekly)1 else 0).dates
    val tasks=days.filter { it<=today }.flatMap { done[it].orEmpty() }
    val points=weights.filter { it.day in days && it.day<=today }
    var names by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val name="QingJi-${if(weekly)"Week" else "Day"}-${days.first()}.png"
    val data=ReportCard(days,days.map { done[it].orEmpty().size },days.map { minutes[it] ?: 0 },
        if(names)tasks.take(2).map { it.task.title } else emptyList(),
        if(numbers && points.isNotEmpty()) (if(weekly)"均重 " else "体重 ")+kilograms(points.map { it.tenths }.average().roundToInt())+" kg" else null,
        Lime.toArgb(),Ink.toArgb(),PaperText.toArgb(),Muted.toArgb())
    val bitmap by produceState<Bitmap?>(null,data) {
        value=null
        value=withContext(Dispatchers.Default) { data.render() }
    }
    fun write(image:Bitmap,to:OutputStream) { to.use { check(image.compress(Bitmap.CompressFormat.PNG,100,it)) } }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri->
        val image=bitmap
        if(uri==null || image==null) { busy=false;return@rememberLauncherForActivityResult }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { write(image,requireNotNull(context.contentResolver.openOutputStream(uri))) }
                message="已保存"
            } catch(e:CancellationException){throw e}
            catch(_:Exception) {message="保存失败，请重试"}
            finally {busy=false}
        }
    }
    PlanPanel(if(weekly)"一周回顾" else "每日回顾",close) {
        bitmap?.let { Image(it.asImageBitmap(),"图片预览",Modifier.weight(1f).fillMaxWidth()) } ?: Spacer(Modifier.weight(1f))
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            if(tasks.isNotEmpty()) Pill("任务名",names) { if(!busy)names=!names }
            if(points.isNotEmpty()) Pill("体重",numbers) { if(!busy)numbers=!numbers }
        }
        if(message.isNotEmpty()) Text(message,color=Muted)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Pill("保存图片",true,Modifier.weight(1f)) {
                if(!busy && bitmap!=null) {
                    busy=true
                    try { save.launch(name) } catch(_:Exception){message="无法打开文件选择器";busy=false}
                }
            }
            Pill("分享",false,Modifier.weight(1f)) {
                val image=bitmap ?: return@Pill
                if(!busy) {
                    busy=true
                    scope.launch {
                        try {
                            val uri=withContext(Dispatchers.IO) {
                                val dir=File(context.cacheDir,"reports").apply { mkdirs() }
                                dir.listFiles()?.filter { it.lastModified()<System.currentTimeMillis()-86400000L }?.forEach { it.delete() }
                                val file=File.createTempFile("qingji-",".png",dir)
                                write(image,file.outputStream())
                                FileProvider.getUriForFile(context,context.packageName+".reports",file)
                            }
                            val intent=Intent(Intent.ACTION_SEND).setType("image/png")
                                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(intent,null))
                        } catch(e:CancellationException){throw e}
                        catch(_:Exception){message="未能分享图片"}
                        finally {busy=false}
                    }
                }
            }
        }
    }
}
