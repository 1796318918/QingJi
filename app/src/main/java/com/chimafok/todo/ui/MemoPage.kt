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
import androidx.compose.ui.text.TextRange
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
        Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回",tint=PaperText)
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
            1 -> if(memo!=null) key(memo.id) { MemoEditor(model,memo,added) }
            else -> if(review!=null) ReviewPage(model,review,added)
        }
    }
}

@Composable
private fun MemoLibrary(model:MemoWorkspace,settings:()->Unit) {
    val memos by model.notes.library.collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("") }
    var purge by remember { mutableStateOf<Memo?>(null) }
    val trash=filter=="回收站"
    val tags=remember(memos) { memos.filterNot { it.second.trashed }.flatMap { it.second.tags }.distinct().sorted() }
    val rows=remember(query,memos,filter) {
        val value=query.trim()
        memos.filter { (note,flags) ->
            flags.trashed==trash && when(filter) {
                "收藏" -> flags.favorite
                "置顶" -> flags.pinned
                else -> !filter.startsWith("#") || filter.drop(1) in flags.tags
            } && (note.title.contains(value,true) || note.body.contains(value,true) ||
                    flags.tags.any { "#$it".contains(value,true) })
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal=21.dp).padding(top=18.dp)) {
        Heading(if(trash) "回收站" else "备忘录",settings) {
            IconButton({ filter=if(trash) "" else "回收站" }) {
                if(trash) Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回备忘录",tint=Lime)
                else Icon(Icons.Default.Delete,"回收站",tint=Muted)
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth().clip(CircleShape).background(Panel).padding(start=17.dp,end=5.dp)
            .height(52.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(Icons.Default.Search,null,tint=Muted)
            Spacer(Modifier.width(10.dp))
            BasicTextField(query,{query=it},Modifier.weight(1f).testTag("searchMemo"),
                textStyle=TextStyle(PaperText,16.sp),cursorBrush=SolidColor(Lime),singleLine=true,
                decorationBox={ inner -> Box { if(query.isEmpty()) Text("搜索备忘录",color=Muted); inner() } })
            if(query.isNotEmpty()) IconButton({query=""}) { Icon(Icons.Default.Close,"清空搜索") }
        }
        if(!trash && (memos.isNotEmpty() || filter.isNotEmpty())) LazyRow(
            Modifier.padding(top=14.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            items(listOf("全部","收藏","置顶")+tags.map { "#$it" }) { name ->
                Pill(name,(filter.ifEmpty { "全部" })==name) { filter=if(name=="全部") "" else name }
            }
        }
        model.error?.let { Text(it,color=Lime,modifier=Modifier.padding(top=12.dp)) }
        if(rows.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.Center) {
                if(!trash) Box(Modifier.size(80.dp).clip(Soft).background(Brush.linearGradient(listOf(tone(0xFF313B26,0xFFE6F5D9),Panel)))
                    .border(1.dp,Rim,Soft).tap { model.open(Memo()) },Alignment.Center) {
                    Icon(Icons.Default.Edit,"写备忘录",Modifier.size(35.dp),Lime)
                }
                Spacer(Modifier.height(20.dp))
                Text(when {
                    trash && query.isBlank() -> "回收站为空"
                    query.isBlank() && filter.isBlank() -> "写下第一篇备忘录"
                    else -> "没有匹配的备忘录"
                },color=Muted,fontSize=18.sp)
            }
        } else LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp),
            contentPadding=PaddingValues(vertical=20.dp)) {
            items(rows,key={it.first.id}) { (note,flags) ->
                val date=Instant.ofEpochMilli(note.updatedAt).atZone(ZoneId.systemDefault())
                val stamp=if(date.toLocalDate()==LocalDate.now()) date.format(DateTimeFormatter.ofPattern("HH:mm"))
                    else shortDay(date.toLocalDate())
                val open=if(trash) Modifier else Modifier.tap { model.open(note) }
                Column(Modifier.fillMaxWidth().animateItem().clip(Soft)
                    .background(Brush.linearGradient(listOf(tone(0xFF242529,0xFFFFFFFF),Panel)))
                    .border(1.dp,Rim,Soft).then(open).padding(start=18.dp,end=12.dp,top=9.dp,bottom=16.dp),
                    verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(flags.pinned) Text("置顶",color=Lime,fontSize=14.sp)
                        Text(note.label,Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.SemiBold,
                            maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(stamp,fontSize=14.sp,color=Muted)
                        if(!trash) IconButton({ model.mark(note) { it.copy(favorite=!it.favorite) } }) {
                            Icon(if(flags.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                if(flags.favorite) "取消收藏" else "收藏",tint=if(flags.favorite) Lime else Muted)
                        }
                    }
                    val content=if(note.title.isBlank()) note.body.trim().substringAfter('\n',"") else note.body.trim()
                    if(content.isNotBlank()) Text(content.take(180),fontSize=16.sp,lineHeight=24.sp,color=Muted,maxLines=2,
                        overflow=TextOverflow.Ellipsis)
                    if(flags.tags.isNotEmpty()) Text(flags.tags.joinToString("  ") { "#$it" },fontSize=15.sp,color=Lime,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(trash) Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        TextButton({ model.mark(note) { it.copy(trashed=false) } }) { Text("恢复",color=Lime) }
                        TextButton({ purge=note }) { Text("永久删除",color=MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
    purge?.let { note ->
        AlertDialog(onDismissRequest={ purge=null },containerColor=Panel,
            title={ Text("永久删除这篇备忘录？") },text={ Text("无法恢复，已创建的待办将保留。") },
            confirmButton={ TextButton({ model.purge(note); purge=null }) { Text("永久删除",color=MaterialTheme.colorScheme.error) } },
            dismissButton={ TextButton({ purge=null }) { Text("取消") } })
    }
}

@Composable
private fun MemoEditor(model:MemoWorkspace,memo:Memo,added:(String,Int)->Unit) {
    var deleting by remember { mutableStateOf(false) }
    var configuring by remember { mutableStateOf(false) }
    var pendingSelection by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var tagging by remember { mutableStateOf(false) }
    var showLinks by remember { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(false) }
    val prefs by model.notes.flags.collectAsStateWithLifecycle(emptyMap())
    val flags=prefs[memo.id] ?: NoteFlags()
    val linked by remember(memo.id) { model.notes.linked(memo.id) }.collectAsStateWithLifecycle(emptyList())
    val keyboard=LocalSoftwareKeyboardController.current
    val focus=remember { FocusRequester() }
    val enabled=!model.busy && !model.saving
    val canAnalyze=enabled && (memo.title.isNotBlank() || memo.body.isNotBlank())
    var body by remember { mutableStateOf(TextFieldValue(memo.body)) }
    val selection=if(preview || body.selection.collapsed) null else body.text.substring(
        body.selection.min,body.selection.max).takeIf { it.isNotBlank() }
    fun change(value:TextFieldValue) {
        if(value.text.length>Memo.BODY || !enabled) return
        if(value.text!=body.text) model.update((model.current ?: memo).copy(body=value.text))
        body=value
    }
    fun addCheck() {
        val from=body.text.lastIndexOf('\n',body.selection.min-1)+1
        val text=body.text.substring(0,from)+"- [ ] "+body.text.substring(from)
        change(TextFieldValue(text,TextRange(body.selection.min+6)))
        focus.requestFocus()
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=21.dp,vertical=16.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            BackCircle { keyboard?.hide(); model.back() }
            Spacer(Modifier.weight(1f))
            TextButton({ keyboard?.hide(); preview=!preview },enabled=enabled) {
                Text(if(preview) "编辑" else "预览",color=if(preview) Lime else PaperText)
            }
            AnimatedContent(model.busy,label="analysis") { busy ->
                Row(Modifier.clip(CircleShape).background(if(busy || !canAnalyze) Subtle else Lime)
                    .then(if(busy || canAnalyze) Modifier.tap {
                        keyboard?.hide()
                        if(busy) model.cancel() else if(!model.key.configured()) {
                            pendingSelection=selection
                            configuring=true
                        } else model.analyze(selection)
                    } else Modifier).height(46.dp).padding(horizontal=12.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    val tint=if(busy) Lime else if(canAnalyze) Ink else Muted
                    if(busy) CircularProgressIndicator(Modifier.size(17.dp),color=Lime,strokeWidth=2.dp)
                    else Spark(tint)
                    Text(if(busy) "取消分析" else if(selection!=null) "分析选区" else "DeepSeek 分析",
                        fontWeight=FontWeight.SemiBold,color=tint,fontSize=15.sp,maxLines=1)
                }
            }
            Box {
                IconButton({menu=true},enabled=enabled) { Icon(Icons.Default.MoreVert,"备忘录选项",tint=PaperText) }
                DropdownMenu(menu,{menu=false},containerColor=Panel) {
                    DropdownMenuItem({Text(if(flags.pinned) "取消置顶" else "置顶")},{
                        menu=false; model.mark(memo) { it.copy(pinned=!it.pinned) }
                    })
                    DropdownMenuItem({Text(if(flags.favorite) "取消收藏" else "收藏")},{
                        menu=false; model.mark(memo) { it.copy(favorite=!it.favorite) }
                    })
                    DropdownMenuItem({Text("标签")},{menu=false;tagging=true})
                    if(!preview) DropdownMenuItem({Text("插入勾选框")},{ menu=false;addCheck() })
                    if(linked.isNotEmpty()) DropdownMenuItem({Text("关联待办  ·  ${linked.size}")},{menu=false;showLinks=true})
                    DropdownMenuItem({Text("移入回收站",color=MaterialTheme.colorScheme.error)},{ menu=false;deleting=true })
                }
            }
        }
        AnimatedVisibility(model.busy) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=12.dp),color=Lime,trackColor=Subtle) }
        model.error?.let { Text(it,color=Lime,modifier=Modifier.padding(top=12.dp)) }
        BasicTextField(memo.title,{ if(it.length<=Memo.TITLE) model.update((model.current ?: memo).copy(title=it)) },
            Modifier.fillMaxWidth().padding(top=24.dp,bottom=10.dp).testTag("memoTitle"),readOnly=!enabled || preview,
            singleLine=true,textStyle=TextStyle(PaperText,27.sp,fontWeight=FontWeight.Bold),cursorBrush=SolidColor(Lime),
            decorationBox={ inner -> Box { if(memo.title.isEmpty()) Text("标题",color=Muted,fontSize=27.sp); inner() } })
        if(flags.tags.isNotEmpty()) Text(flags.tags.joinToString("  ") { "#$it" },
            Modifier.clip(Soft).tap { tagging=true }.padding(bottom=10.dp),fontSize=15.sp,color=Lime,
            maxLines=1,overflow=TextOverflow.Ellipsis)
        if(preview) NotePreview(body.text,Modifier.weight(1f).fillMaxWidth(),enabled) { change(TextFieldValue(it)) }
        else BasicTextField(body,::change,
            Modifier.weight(1f).fillMaxWidth().focusRequester(focus).testTag("memoBody"),readOnly=!enabled,
            textStyle=TextStyle(tone(0xFFE3E3E8,0xFF303932),18.sp,lineHeight=30.sp),cursorBrush=SolidColor(Lime),
            decorationBox={ inner -> Box { if(memo.body.isEmpty()) Text("写点什么…",fontSize=18.sp,color=Muted); inner() } })
        if(selection!=null && enabled) Pill("选区转待办",true,Modifier.fillMaxWidth()) {
            keyboard?.hide(); model.analyze(selection,offline=true)
        } else if(memo.title.isNotEmpty() || memo.body.isNotEmpty()) Row(verticalAlignment=Alignment.CenterVertically) {
            Text(if(model.dirty) "保存中…" else "已保存",color=Muted,fontSize=14.sp,modifier=Modifier.weight(1f))
            if(linked.isNotEmpty()) TextButton({showLinks=true}) { Text("关联待办  ·  ${linked.size}",color=Lime) }
        }
    }
    LaunchedEffect(Unit) { if(!preview && memo.title.isEmpty() && memo.body.isEmpty()) focus.requestFocus() }
    if(configuring) KeyDialog(model.key,true,quick=pendingSelection!=null) {
        configuring=false
        if(it) model.analyze(pendingSelection)
        pendingSelection=null
    }
    if(deleting) AlertDialog(onDismissRequest={ deleting=false },containerColor=Panel,
        title={ Text("移入回收站？") },
        confirmButton={ TextButton({ deleting=false; model.back(true) }) { Text("移入",color=MaterialTheme.colorScheme.error) } },
        dismissButton={ TextButton({ deleting=false }) { Text("取消") } })
    if(tagging) {
        var value by remember { mutableStateOf(flags.tags.joinToString(" ")) }
        val names=value.split(Regex("[#，,\\s]+")).filter { it.isNotBlank() }.distinct()
        val valid=names.size<=12 && names.all { it.length<=32 }
        AlertDialog(onDismissRequest={tagging=false},containerColor=Panel,title={Text("标签")},text={
            OutlinedTextField(value,{if(it.length<=500) value=it},isError=!valid,
                placeholder={Text("用空格分隔")},maxLines=5,shape=Soft)
        },confirmButton={TextButton({
            tagging=false; model.mark(memo) { it.copy(tags=names) }
        },enabled=valid) { Text("保存",color=Lime) }},dismissButton={ TextButton({ tagging=false }) { Text("取消") } })
    }
    if(showLinks) AlertDialog(onDismissRequest={showLinks=false},containerColor=Panel,title={Text("关联待办")},text={
        LazyColumn(Modifier.heightIn(max=380.dp)) {
            items(linked,key={it.task.id}) { entry ->
                Text(entry.task.title,Modifier.fillMaxWidth().clip(Soft).tap {
                    showLinks=false
                    model.flush()
                    added(entry.task.id,0)
                }.padding(14.dp),fontSize=17.sp)
            }
        }
    },confirmButton={TextButton({showLinks=false}) { Text("返回") }})
}
