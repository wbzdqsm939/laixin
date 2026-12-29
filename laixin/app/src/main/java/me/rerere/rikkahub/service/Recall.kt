package me.rerere.rikkahub.service

object Recall {
    fun summary(raw:String,old:String):Pair<String,String>? {
        val merged=raw.substringBefore("<<<SEGMENT>>>").trim()
        if(merged.isBlank() || merged==old.trim()) return null
        return merged to raw.substringAfter("<<<SEGMENT>>>",merged).trim().ifBlank { merged }
    }
    internal fun words(text:String):Set<String> = Regex("[a-z0-9]{2,}|[一-龥]+")
        .findAll(text.lowercase()).flatMap { match ->
            val s=match.value
            if(s.first()<'一') listOf(s) else s.windowed(2)
        }.filterNot { it in setOf("我们","记得","还记","那天","什么","怎么","时候","之前","可以","那个","一下","你说","以前","the","and","you") }.toSet()
    fun estimate(text:String):Int {
        var ascii=0
        var wide=0
        for(ch in text) if(ch.code<128) ascii++ else wide++
        return 5+wide+(ascii+2)/3
    }
    fun select(query:String,count:Int,text:(Int)->String):List<Int> {
        val keys=words(query.takeLast(240))
        if(keys.isEmpty()) return emptyList()
        val best=mutableListOf<Pair<Int,Int>>()
        for(i in count-1 downTo 0) {
            val s=text(i).take(5000).lowercase()
            val score=keys.count { it in s }
            if(score>0) {
                val index=best.indexOfFirst { it.second<score }.let { if(it<0) best.size else it }
                if(index<2) best.add(index,i to score)
                if(best.size>2) best.removeAt(2)
            }
        }
        return best.map { it.first }
    }
}
