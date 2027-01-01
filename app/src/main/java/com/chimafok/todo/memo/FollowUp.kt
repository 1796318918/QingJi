package com.chimafok.todo.memo

import java.time.LocalDate
import java.time.LocalTime

/** One-based ordinals always refer to the current visible review, never database IDs. */
internal data class Amendment(
    val indexes:List<Int> = emptyList(),val first:Int?=null,
    val keepOnly:Boolean=false,val include:Boolean?=null,
    val date:LocalDate?=null,val time:LocalTime?=null,val shift:Int?=null,
    val labels:List<String> = emptyList(),val minutes:Int?=null,val pick:Boolean=false,
    val rename:String?=null,val complete:Boolean=false,val selectedCount:Int?=null
) {
    init {
        require(listOfNotNull(first).plus(indexes).all { it in 1..10000 })
        require(shift==null || shift in -1440..1440)
        require(rename==null || rename.isNotBlank() && rename.length<=200)
        require(!keepOnly || first!=null || indexes.isNotEmpty())
        require(include!=null || altersData)
    }
    val altersData get()=date!=null || time!=null || shift!=null || labels.isNotEmpty() ||
        minutes!=null || pick || rename!=null || complete

    fun targets(count:Int,selected:Set<Int>):Set<Int> {
        if(selectedCount!=null && selected.size!=selectedCount) throw AnalysisFailure("请先勾选要调整的 $selectedCount 项")
        val result=when {
            first!=null -> (1..first).toSet()
            indexes.isNotEmpty() -> indexes.toSet()
            else -> selected
        }
        if(result.isEmpty() || result.any { it !in 1..count }) throw AnalysisFailure("请指定预览里有效的序号")
        return result
    }

    fun schedule(oldDay:LocalDate?,oldTime:LocalTime?):Pair<LocalDate?,LocalTime?> {
        val next=date ?: oldDay
        val clock=time ?: oldTime
        if(shift==null) return next to clock
        if(next==null || clock==null) throw AnalysisFailure("这项没有具体时间，请先指定日期和时间")
        val value=next.atTime(clock).plusMinutes(shift.toLong())
        return value.toLocalDate() to value.toLocalTime()
    }

    fun apply(items:List<Suggestion>):List<Suggestion> {
        val target=targets(items.size,items.indices.filter { items[it].selected }.map { it+1 }.toSet())
        return items.mapIndexed { i,item ->
            if(i+1 !in target) {
                if(keepOnly) item.copy(selected=false) else item
            } else {
                if(altersData && (item.amount!=null || item.appendTo!=null || complete))
                    throw AnalysisFailure("请单独编辑这一项")
                val (due,clock)=schedule(item.due,item.time)
                val result=item.copy(selected=include ?: true,title=rename ?: item.title,due=due,time=clock,
                    labels=(item.labels+labels).distinct(),minutes=minutes ?: item.minutes,pick=pick || item.pick)
                if(!result.valid(false)) throw AnalysisFailure("请检查日期和时间")
                result
            }
        }
    }
}

internal fun parseMinutes(row:Map<*,*>):Int?=row["minutes"]?.let {
    Math.toIntExact(it as Long).also { n -> require(n in 1..1440) }
}
internal fun parseLabels(row:Map<*,*>):List<String> =(row["labels"] as? List<*>).orEmpty().map {
    (it as String).trim().removePrefix("#").also { name -> require(name.length in 1..50) }
}.distinct().also { require(it.size<=12) }

private fun numeral(s:String)=s.toIntOrNull() ?: "零一二三四五六七八九十".indexOf(s.replace("两","二"))

internal fun localAmendments(input:String):List<Amendment>? {
    val parts=input.replace(Regex("\\s"),"").trimEnd('。','！','!').split(Regex("[，,、；;。]+"))
    if(parts.size !in 1..24) return null
    val number="([1-9][0-9]{0,3}|[一二两三四五六七八九十])"
    return parts.map { part ->
        val text=part.removePrefix("帮我").removePrefix("把").removePrefix("将")
        Regex("(?:只要|只选|只保留)前"+number+"(?:个|项|件)?(?:任务|待办)?").matchEntire(text)?.let {
            return@map Amendment(first=numeral(it.groupValues[1]),keepOnly=true,include=true)
        }
        val individual=Regex("^第"+number+"(?:个|项|件)?(?:任务|待办)?").find(text)
        val n=individual?.let { listOf(numeral(it.groupValues[1])) }.orEmpty()
        val many=Regex("^(?:这|前)"+number+"(?:个|项|件)(?:任务|待办)?").find(text)
        val first=many?.let { numeral(it.groupValues[1]) }
        val action=text.drop(individual?.value?.length ?: many?.value?.length ?: 0)
            .replace(Regex("^(?:这几项|这些|选中的|全部|所有|都)?(?:任务|待办)?(?:都)?"),"")
        if(n.isNotEmpty() && action in listOf("不要了","不要","取消","取消选择","去掉","删掉","删除","移除","不选"))
            return@map Amendment(n,include=false)
        if(n.isNotEmpty() && action in listOf("要","保留","恢复","选上","选中"))
            return@map Amendment(n,include=true)
        if(action.matches(Regex("(?:设为|设成|作为|列为|改为|加入|标为|设置为)?(?:今天的?|今日的?)?重点")))
            return@map if(many?.value?.startsWith("这")==true) Amendment(selectedCount=first,pick=true)
                else Amendment(n,first,pick=true)
        if(action in listOf("完成","完成了","标记完成","标记为完成","标记为已完成"))
            return@map Amendment(n,first,complete=true)
        Regex("(?:改名为|改名成|重命名为)(.+)").matchEntire(action)?.let {
            return@map Amendment(n,first,rename=it.groupValues[1])
        }
        Regex("(?:加(?:上)?标签|打上标签|标签设为|添加标签|打标签)[#：:]?(.{1,50})").matchEntire(action)?.let {
            return@map Amendment(n,first,labels=listOf(it.groupValues[1]))
        }
        Regex("(?:预计|用时|预计用时|耗时)([1-9][0-9]{0,3})分钟").matchEntire(action)?.let {
            return@map Amendment(n,first,minutes=it.groupValues[1].toInt().also { length -> require(length<=1440) })
        }
        Regex("(提前|推迟|延后|往后推|往前挪)(?:一点|一会儿?|([0-9]{1,4})分(?:钟)?)").matchEntire(action)?.let {
            val sign=if(it.groupValues[1] in listOf("提前","往前挪")) -1 else 1
            return@map Amendment(n,first,shift=sign*(it.groupValues[2].toIntOrNull() ?: 15))
        }
        Regex("(?:改到|放到|放|推到|挪到|调整到|改成|改为|安排到|移到)?(今天|明天|后天)?(?:([0-9]{1,2})[:：]([0-9]{2}))?")
            .matchEntire(action)?.takeIf { it.groupValues.drop(1).any(String::isNotBlank) }?.let {
                val day=it.groupValues[1].takeIf(String::isNotBlank)?.let { name -> LocalDate.now()
                    .plusDays(when(name) { "后天"->2; "明天"->1; else->0 }) }
                val time=it.groupValues[2].toIntOrNull()?.let { hour -> LocalTime.of(hour,it.groupValues[3].toInt()) }
                return@map Amendment(n,first,date=day,time=time)
            }
        return null
    }
}

internal fun parseAmendment(row:Map<*,*>):Amendment {
    fun number(value:Any?)=value?.let { Math.toIntExact(it as Long) }
    fun safeDay(s:String)=LocalDate.parse(s).also { require(it.year in 1..9999) }
    val ordinals=(row["indexes"] as? List<*>)?.map { requireNotNull(number(it)) }.orEmpty()
    val first=number(row["first"])
    // Externally supplied edits must explicitly name their target.
    require(ordinals.isNotEmpty() || first!=null || row["selected"]==true)
    require(row.keys.all { it in setOf("indexes","first","selected","only","include","date","time",
        "shift","labels","minutes","pick","rename","complete") })
    return Amendment(indexes=ordinals,first=first,keepOnly=row["only"]==true,include=row["include"] as? Boolean,
        date=(row["date"] as? String)?.let(::safeDay),
        time=(row["time"] as? String)?.let { require(it.length==5);LocalTime.parse(it) },
        shift=number(row["shift"]),labels=parseLabels(row),minutes=parseMinutes(row),
        pick=row["pick"]==true,rename=(row["rename"] as? String)?.trim(),complete=row["complete"]==true)
}
