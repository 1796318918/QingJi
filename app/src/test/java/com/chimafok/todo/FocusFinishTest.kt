package com.chimafok.todo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import com.chimafok.todo.ui.*
import com.chimafok.todo.reminders.FocusMode
import com.chimafok.todo.reminders.TaskAlerts.Countdown
import com.chimafok.todo.data.Extra
import com.chimafok.todo.data.focusMinutes
import com.chimafok.todo.data.focusSlices
import com.chimafok.todo.reminders.snapshotJson
import com.chimafok.todo.reminders.readRunningClock
import com.chimafok.todo.reminders.runningJson
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FocusFinishTest {
    @Test fun splitAtMidnightAndExcludePause() {
        val t=LocalDate.of(2026,12,22)
        val zone=ZoneId.of("Asia/Shanghai")
        val midnight=t.atStartOfDay(zone).toInstant().toEpochMilli()
        val a=Countdown("task",1,midnight+60000,"original",false,false,120_000,start=midnight-60000)
        val paused=a.seal(midnight+10_000).copy(paused=50_000,token="pause")
        val b=readRunningClock(paused.runningJson())
        check(b.elapsed(midnight+510_000)==70_000L)
        val active=b.copy(start=midnight+510_000,paused=0,until=midnight+560_000,token="resume")
        val complete=active.seal(midnight+750_000)
        val record=Extra("focus",complete.sessionId,complete.snapshotJson().toString())
        check(complete.elapsed()==120_000L && complete.sessionId==a.sessionId)
        check(focusMinutes(listOf(record),zone)==mapOf(t.minusDays(1) to 1,t to 1))
        check(focusSlices(listOf(record)).size==2)
        check(complete.copy(mode=FocusMode.POMODORO,round=4).breakMinutes==15)
        check(complete.copy(mode=FocusMode.POMODORO,round=3).breakMinutes==5)
    }

    @Test fun fourEndings() {
        val record=System.getenv("QING_RECORD")=="yes"
        val out=File(System.getenv("QING_PREVIEW_DIR"),"finish20")
        if(record) out.mkdirs()
        for(scene in Scene.entries) for(wide in listOf(false,true)) {
            val art=if(scene==Scene.STARS) null else ClockArt(scene,wide)
            val cloud=if(scene==Scene.STARS) Cloud(Numerals.shapes) else null
            val bmp=Bitmap.createBitmap(if(wide) 960 else 520,if(wide) 440 else 1000,Bitmap.Config.ARGB_8888)
            val c=Canvas(bmp)
            val samples=IntArray(32*bmp.width)
            fun sample():Int {
                bmp.getPixels(samples,0,bmp.width,0,bmp.height*2/5,bmp.width,32)
                return samples.contentHashCode()
            }
            var before=0
            for(i in if(record && !wide) 0..39 else listOf(0,14,39)) {
                val time=i/25f+1f
                val phase=((i-9)/19f).coerceIn(0f,1f)
                val digits=if(i<9) "00:01" else "00:00"
                val w=bmp.width.toFloat()
                val h=bmp.height.toFloat()
                c.drawColor(if(wide) 0xfff3f6f1.toInt() else 0xff070a0b.toInt())
                art?.frame(c,w,h,digits,time,1f,true,phase)
                cloud?.render(c,w,h,wide,wide,digits,.016f,false,false,phase)
                if(i==0) before=sample()
                if(record && (!wide || i==39)) {
                    File(out,if(wide) "$scene-wide.png" else "$scene-$i.png").outputStream().use {
                        check(bmp.compress(Bitmap.CompressFormat.PNG,100,it))
                    }
                }
            }
            check(sample()!=before)
            bmp.recycle()
        }
    }
}
