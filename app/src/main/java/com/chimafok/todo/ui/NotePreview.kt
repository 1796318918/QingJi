package com.chimafok.todo.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

private val checkbox=Regex("""^\s*[-*] \[([ xX])]\s+""")
private val accents=Regex("""\*\*([^*]+)\*\*|`([^`]+)`""")

private fun markdown(text:String)=buildAnnotatedString {
    var end=0
    for(m in accents.findAll(text)) {
        append(text.substring(end,m.range.first))
        if(m.groups[1]!=null) withStyle(SpanStyle(fontWeight=FontWeight.Bold)) { append(m.groupValues[1]) }
        else withStyle(SpanStyle(fontFamily=FontFamily.Monospace,background=Subtle,color=Lime)) { append(m.groupValues[2]) }
        end=m.range.last+1
    }
    append(text.substring(end))
}

@Composable
internal fun NotePreview(body:String,modifier:Modifier,enabled:Boolean,change:(String)->Unit) {
    val lines=remember(body) { body.split('\n') }
    LazyColumn(modifier,contentPadding=PaddingValues(bottom=30.dp)) {
        itemsIndexed(lines) { index,line ->
            val check=checkbox.find(line)
            val checked=check!=null && check.groupValues[1]!=" "
            val level=line.takeWhile { it=='#' }.length.takeIf { it in 1..3 && line.getOrNull(it)==' ' } ?: 0
            val quote=line.startsWith("> ")
            val text=when {
                check!=null -> line.drop(check.value.length)
                level>0 -> line.drop(level+1)
                quote -> line.drop(2)
                line.startsWith("- ") || line.startsWith("* ") -> "•  "+line.drop(2)
                else -> line
            }
            val toggle=if(enabled && check!=null) Modifier.clip(Soft).tap {
                val cursor=check.groups[1]!!.range
                val edited=line.replaceRange(cursor,if(checked) " " else "x")
                change(lines.toMutableList().apply { set(index,edited) }.joinToString("\n"))
            } else Modifier
            Row(Modifier.fillMaxWidth().then(toggle).padding(vertical=if(level>0) 9.dp else 3.dp),
                verticalAlignment=Alignment.CenterVertically) {
                if(check!=null) Box(Modifier.size(42.dp),Alignment.Center) {
                    CompletionMark(checked,false,false)
                }
                if(quote) Text("▎",color=Lime,fontSize=20.sp)
                Text(markdown(text),fontSize=when(level) { 1->26.sp; 2->22.sp; 3->20.sp; else->18.sp },
                    lineHeight=30.sp,color=if(checked || quote) Muted else PaperText,
                    fontWeight=if(level>0) FontWeight.Bold else FontWeight.Normal,
                    textDecoration=if(checked) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
            }
        }
    }
}
