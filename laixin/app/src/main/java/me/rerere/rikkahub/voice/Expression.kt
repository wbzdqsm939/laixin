package me.rerere.rikkahub.voice

import kotlin.math.*

/** 16 kHz mono. 40 ms analysis window, 20 ms stride. All comparisons are within one clip. */
object Expression {
    private data class Frame(val at:Int,val level:Double,val pitch:Double,val brightness:Double,val clarity:Double=0.0)
    private fun median(a:List<Double>)=a.sorted()[a.size/2]
    private fun frame(s:ShortArray,start:Int,gate:Double):Frame {
        val x=DoubleArray(160){i -> val k=start+4*i; (s[k]+s[k+1]+s[k+2]+s[k+3])/4.0 }
        val mean=x.average()
        var energy=0.0
        var delta=0.0
        for(i in x.indices){
            x[i]-=mean
            energy+=x[i]*x[i]
            val k=start+i*4
            for(j in 1..3){ val d=(s[k+j]-s[k+j-1]).toDouble();delta+=d*d }
        }
        val rms=sqrt(energy/160)
        val ms=start/16+20
        if(rms<gate)return Frame(ms,rms,0.0,0.0)
        val corr=DoubleArray(56)
        for(lag in 8..55){
            var cross=0.0;var a=0.0;var b=0.0
            for(i in lag until x.size){val l=x[i];val r=x[i-lag];cross+=l*r;a+=l*l;b+=r*r}
            corr[lag]=cross/sqrt(a*b+1.0)
        }
        val threshold=max(.68,corr.max()*.92)
        val period=(9..54).firstOrNull {corr[it]>=threshold && corr[it]>=corr[it-1] && corr[it]>corr[it+1]}
            ?: return Frame(ms,rms,0.0,0.0)
        val pitch=4000.0/period
        return Frame(ms,rms,pitch,sqrt(delta/(energy*3))/pitch,corr[period])
    }
    data class Hint(val start:Int,val end:Int,val label:String,val priority:Int=2)
    fun levels(pcm:ShortArray,n:Int)=DoubleArray((n+319)/320){i->
        var sum=0.0
        for(j in i*320 until min(n,i*320+320)) sum+=pcm[j].toDouble()*pcm[j]
        sqrt(sum/320)
    }
    fun analyse(pcm:ShortArray,n:Int,spoken:List<IntRange>):List<Hint> {
        if(n<640 || spoken.isEmpty())return emptyList()
        val rms=levels(pcm,n).sorted()
        val gate=max(45.0,rms[rms.size*9/10]*.075)
        val frames=(0..n-640 step 320).map {frame(pcm,it,gate)}.filter { f-> spoken.any{f.at in it} }
        val v=frames.filter {it.pitch>0}
        if(v.size<10)return emptyList()
        val out=mutableListOf<Hint>()
        val p=median(v.map{it.pitch});val level=median(v.map{it.level});val bright=median(v.map{it.brightness})
        val clear=median(v.map{it.clarity})
        val windows=v.groupBy{it.at/400}.values
        for(w in windows){
            if(w.size<9 || w.zipWithNext().any { (a,b)->b.at-a.at>100 })continue
            val at=w.first().at; val end=w.last().at
            val f=median(w.map{it.pitch});val power=median(w.map{it.level})/level
            val tint=median(w.map{it.brightness})/bright
            val cues=mutableListOf<String>()
            when {
                f>p*1.23 && f<p*1.85 -> cues.add("音调抬高")
                f<p*.80 && f>p*.56 -> cues.add("音调降低")
                f>=300 -> cues.add("音高较高")
            }
            when {
                power<.55 && tint<.9 -> cues.add("声音变轻、偏柔")
                power>1.65 && tint>1.15 -> cues.add("发声更响、更硬")
                power<.48 -> cues.add("声音放轻")
                power>1.88 -> cues.add("音量变大")
                tint>1.6 -> cues.add("音色偏亮")
                tint<.62 -> cues.add("音色偏暗")
            }
            val irregular=w.count { it.clarity<.81 }
            if(w.size>=13 && irregular>=w.size*.65 && clear>.89 && power>.65 && w.all {it.pitch/f in .76..1.28}) cues.add("声音有些粗糙，可能带沙哑感")
            if(cues.isNotEmpty())out.add(Hint(at,end,cues.joinToString("、"),1))
        }
        for(range in spoken){
            val part=v.filter {it.at in range}
            if(part.size<15)continue
            val tail=part.takeLastWhile {it.at>=part.last().at-340}
            if(tail.size<10 || tail.zipWithNext().any{(a,b)->b.at-a.at>60})continue
            val ratio=median(tail.takeLast(4).map {it.pitch})/median(tail.take(4).map {it.pitch})
            val change=when(ratio){in 1.18..1.85->"上扬";in .54.. .84->"下落";else->""}
            val soft=median(tail.takeLast(6).map {it.level})<level*.64
            val detail=listOfNotNull("放轻".takeIf{soft},change.takeIf{it.isNotEmpty()}).joinToString("、")
            if(detail.isNotEmpty())out.add(Hint(tail.first().at,tail.last().at,"尾音$detail"))
        }
        return out
    }
}
