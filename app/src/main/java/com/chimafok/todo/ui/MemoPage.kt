package com.chimafok.todo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chimafok.todo.data.Memo
import com.chimafok.todo.memo.*
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
internal fun FlashSettings(key:FlashKey) {
    var show by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(key.configured()) }
    Row(Modifier.fillMaxWidth().clip(Soft).background(Subtle).tap { show=true }.padding(16.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Spark(Lime)
        Spacer(Modifier.width(10.dp))
        Text("DeepSeek Flash",Modifier.weight(1f),fontSize=17.sp,fontWeight=FontWeight.SemiBold)
        Text(if (active) "已配置  ›" else "设置 Key  ›",color=if (active) Lime else Muted)
    }
    if(show) KeyDialog(key,false) { active=key.configured(); show=false }
}

@Composable
internal fun KeyDialog(key:FlashKey,analyze:Boolean,quick:Boolean=false,dismiss:(Boolean)->Unit) {
    var secret by remember { mutableStateOf("") }
    var failure by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    fun save(clear:Boolean) {
        if(working) return
        working=true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { if(clear) key.clear() else key.save(secret) }
                secret=""
                dismiss(!clear)
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { failure=true }
            finally { working=false }
        }
    }
    AlertDialog(onDismissRequest={ if(!working) dismiss(false) },containerColor=Panel,
        title={ Text("DeepSeek Flash") },text={
            Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(if(quick) "仅发送当前输入与当地时间。" else "点分析时，仅发送当前备忘录与当地时间。",color=Muted)
                OutlinedTextField(secret,{ secret=it; failure=false },Modifier.fillMaxWidth().testTag("flashKey"),
                    label={ Text(if(key.configured()) "更换 API Key" else "API Key") },singleLine=true,
                    visualTransformation=PasswordVisualTransformation(),isError=failure,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password,autoCorrectEnabled=false))
                if(failure) Text("保存失败，请检查密钥",color=MaterialTheme.colorScheme.error)
                if(key.configured()) TextButton({ save(true) }) { Text("清除密钥",color=MaterialTheme.colorScheme.error) }
            }
        },confirmButton={ TextButton({ save(false) },enabled=!working && secret.isNotBlank()) {
            Text(if(analyze) "保存并分析" else "保存",color=Lime) } },
        dismissButton={ TextButton({ dismiss(false) },enabled=!working) { Text("取消",color=Muted) } })
}

@Composable
internal fun Spark(tint:Color) {
    Canvas(Modifier.size(24.dp)) {
        fun star(x:Float,y:Float,r:Float) {
            val path=Path().apply {
                moveTo(x,y-r)
                quadraticTo(x,y,x+r,y)
                quadraticTo(x,y,x,y+r)
                quadraticTo(x,y,x-r,y)
                quadraticTo(x,y,x,y-r)
                close()
            }
            drawPath(path,tint)
        }
        val u=size.width/24
        star(10*u,14*u,10*u); star(19*u,5*u,5*u)
    }
}

@Composable
internal fun BackCircle(action:()->Unit) {
    Box(Modifier.size(46.dp).clip(CircleShape).background(Panel).tap(action=action),Alignment.Center) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回",tint=Color.White)
    }
}

@Composable
internal fun MemoPage(model:MemoWorkspace, settings:()->Unit, added:(String,Int)->Unit) {
    val memo=model.current
    val review=model.review
    BackHandler(memo!=null) { if(model.busy) model.cancel() else model.back() }
    AnimatedContent(if(review!=null) 2 else if(memo!=null) 1 else 0,transitionSpec={
        val sign=if(targetState>initialState) 1 else -1
        (fadeIn() + slideInHorizontally(bounce()) { sign*it/5 }) togetherWith
            (fadeOut(tween(120))+slideOutHorizontally { -sign*it/6 })
    },label="memo pages") { step ->
        when(step) {
            0 -> MemoLibrary(model,settings)
            1 -> if(memo!=null) key(memo.id) { MemoEditor(model,memo) }
            else -> if(review!=null) ReviewPage(model,review,added)
        }
    }
}

@Composable
private fun MemoLibrary(model:MemoWorkspace,settings:()->Unit) {
    val memos by model.all.collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    val rows=remember(query,memos) { memos.filter {
        it.title.contains(query.trim(),true) || it.body.contains(query.trim(),true)
    } }
    Column(Modifier.fillMaxSize().padding(horizontal=21.dp).padding(top=18.dp)) {
        Heading("备忘录",settings)
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth().clip(CircleShape).background(Panel).padding(start=17.dp,end=5.dp)
            .height(52.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(Icons.Default.Search,null,tint=Muted)
            Spacer(Modifier.width(10.dp))
            BasicTextField(query,{query=it},Modifier.weight(1f).testTag("searchMemo"),
                textStyle=TextStyle(Color.White,16.sp),cursorBrush=SolidColor(Lime),singleLine=true,
                decorationBox={ inner -> Box { if(query.isEmpty()) Text("搜索备忘录",color=Muted); inner() } })
            if(query.isNotEmpty()) IconButton({query=""}) { Icon(Icons.Default.Close,"清空搜索") }
        }
        if(rows.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.Center) {
                Box(Modifier.size(80.dp).clip(Soft).background(Brush.linearGradient(listOf(Color(0xFF313B26),Panel)))
                    .border(1.dp,Rim,Soft).tap { model.open(Memo()) },Alignment.Center) {
                    Icon(Icons.Default.Edit,"写备忘录",Modifier.size(35.dp),Lime)
                }
                Spacer(Modifier.height(20.dp))
                Text(if(query.isBlank()) "写下第一篇备忘录" else "没有匹配的备忘录",color=Muted,fontSize=18.sp)
            }
        } else LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp),
            contentPadding=PaddingValues(vertical=20.dp)) {
            items(rows,key={it.id}) { note ->
                val date=Instant.ofEpochMilli(note.updatedAt).atZone(ZoneId.systemDefault())
                val stamp=if(date.toLocalDate()==LocalDate.now()) date.format(DateTimeFormatter.ofPattern("HH:mm"))
                    else shortDay(date.toLocalDate())
                Column(Modifier.fillMaxWidth().animateItem().clip(Soft)
                    .background(Brush.linearGradient(listOf(Color(0xFF242529),Panel)))
                    .border(1.dp,Rim,Soft).tap { model.open(note) }.padding(19.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(4.dp,18.dp).background(Citrus,CircleShape))
                        Text(note.label,Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.SemiBold,
                            maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(stamp,fontSize=14.sp,color=Muted)
                    }
                    val content=if(note.title.isBlank()) note.body.trim().substringAfter('\n',"") else note.body.trim()
                    if(content.isNotBlank()) Text(content.take(180),fontSize=16.sp,lineHeight=24.sp,color=Muted,maxLines=2,
                        overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun MemoEditor(model:MemoWorkspace,memo:Memo) {
    var deleting by remember { mutableStateOf(false) }
    var configuring by remember { mutableStateOf(false) }
    val keyboard=LocalSoftwareKeyboardController.current
    val focus=remember { FocusRequester() }
    val enabled=!model.busy && !model.saving
    val canAnalyze=enabled && (memo.title.isNotBlank() || memo.body.isNotBlank())
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=21.dp,vertical=16.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            BackCircle { keyboard?.hide(); model.back() }
            Spacer(Modifier.weight(1f))
            AnimatedContent(model.busy,label="analysis") { busy ->
                Row(Modifier.clip(CircleShape).background(if (busy || !canAnalyze) Subtle else Lime)
                    .then(if(busy || canAnalyze) Modifier.tap {
                        keyboard?.hide()
                        if(busy) model.cancel() else if(!model.key.configured()) configuring=true else model.analyze()
                    } else Modifier).height(46.dp).padding(horizontal=14.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    val tint=if(busy) Lime else if(canAnalyze) Ink else Muted
                    if(busy) CircularProgressIndicator(Modifier.size(17.dp),color=Lime,strokeWidth=2.dp) else Spark(tint)
                    Text(if(busy) "取消分析" else "DeepSeek 分析",fontWeight=FontWeight.SemiBold,color=tint,fontSize=15.sp)
                }
            }
            Spacer(Modifier.width(6.dp))
            IconButton({deleting=true},enabled=enabled) { Icon(Icons.Default.Delete,"删除备忘录",tint=Muted) }
        }
        AnimatedVisibility(model.busy) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=12.dp),color=Lime,trackColor=Subtle) }
        model.error?.let { Text(it,color=Lime,modifier=Modifier.padding(top=12.dp)) }
        BasicTextField(memo.title,{ if(it.length<=Memo.TITLE) model.update((model.current ?: memo).copy(title=it)) },
            Modifier.fillMaxWidth().padding(top=26.dp,bottom=12.dp).testTag("memoTitle"),readOnly=!enabled,
            singleLine=true,textStyle=TextStyle(Color.White,27.sp,fontWeight=FontWeight.Bold),cursorBrush=SolidColor(Lime),
            decorationBox={ inner -> Box { if(memo.title.isEmpty()) Text("标题",color=Muted,fontSize=27.sp); inner() } })
        BasicTextField(memo.body,{ if(it.length<=Memo.BODY) model.update((model.current ?: memo).copy(body=it)) },
            Modifier.weight(1f).fillMaxWidth().focusRequester(focus).testTag("memoBody"),readOnly=!enabled,
            textStyle=TextStyle(Color(0xFFE3E3E8),18.sp,lineHeight=30.sp),cursorBrush=SolidColor(Lime),
            decorationBox={ inner -> Box { if(memo.body.isEmpty()) Text("写点什么…",fontSize=18.sp,color=Muted); inner() } })
        if(memo.title.isNotEmpty() || memo.body.isNotEmpty()) Text(
            if(model.dirty) "保存中…" else "已保存",color=Muted,fontSize=14.sp,modifier=Modifier.padding(top=6.dp))
    }
    LaunchedEffect(Unit) { if(memo.title.isEmpty() && memo.body.isEmpty()) focus.requestFocus() }
    if(configuring) KeyDialog(model.key,true) { configuring=false; if(it) model.analyze() }
    if(deleting) AlertDialog(onDismissRequest={ deleting=false },containerColor=Panel,
        title={ Text("删除这篇备忘录？") },
        confirmButton={ TextButton({ deleting=false; model.back(true) }) { Text("删除",color=MaterialTheme.colorScheme.error) } },
        dismissButton={ TextButton({ deleting=false }) { Text("取消") } })
}
