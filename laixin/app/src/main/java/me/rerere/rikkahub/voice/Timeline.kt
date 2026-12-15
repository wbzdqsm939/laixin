package me.rerere.rikkahub.voice

import com.k2fsa.sherpa.onnx.*
import java.io.File
import kotlin.math.*
import me.rerere.rikkahub.voice.Expression.Hint

object Timeline {
    val events=mapOf("speech" to "人声", "bgm" to "背景音乐", "music" to "背景音乐", "laughter" to "笑声", "laugh" to "笑声", "applause" to "掌声", "cry" to "哭声", "crying" to "哭声", "cough" to "咳嗽声", "breath" to "呼吸声", "sing" to "歌声", "sneeze" to "喷嚏声", "speech_noise" to "夹杂噪声的人声", "gbg" to "其他杂音", "event_unk" to "未辨明的声音")
    private fun key(s:String)=s.removePrefix("<|").removeSuffix("|>").lowercase()
    private val classes=mapOf(8 to "喊声",11 to "喊声",14 to "尖叫声",15 to "耳语声",16 to "笑声",17 to "笑声",18 to "笑声",19 to "笑声",20 to "笑声",21 to "笑声",22 to "哭声",23 to "哭声",24 to "呜咽声",26 to "叹气声",27 to "歌声",28 to "合唱",32 to "歌声",33 to "歌声",34 to "歌声",36 to "说唱",37 to "哼唱",40 to "口哨声",41 to "呼吸声",42 to "喘息声",43 to "鼾声",44 to "吸气声",45 to "喘息声",47 to "咳嗽声",48 to "清嗓声",49 to "喷嚏声",50 to "吸鼻声",53 to "脚步声",54 to "咀嚼声",59 to "打嗝声",62 to "响指声",63 to "掌声",67 to "掌声",68 to "人群说话声",69 to "人群声",70 to "嘈杂人声",72 to "动物声",74 to "狗的叫声",75 to "犬吠声",81 to "猫的叫声",111 to "鸟声",112 to "鸟鸣声",137 to "音乐",138 to "乐器声",200 to "铃声",283 to "风声",285 to "麦克风风噪",287 to "雷声",288 to "水声",289 to "雨声",291 to "雨声",300 to "车辆声",307 to "汽车声",308 to "喇叭声",327 to "道路噪声",329 to "火车声",354 to "门声",355 to "门铃声",359 to "敲击声",384 to "打字声",386 to "键盘声",390 to "电话铃声",396 to "警笛声",487 to "窸窣声",496 to "嗡嗡声",513 to "噪声",514 to "环境噪声",515 to "静电噪声",520 to "白噪声")
    private fun ranges(samples:FloatArray,model:File):List<IntRange>{
        val chunks=mutableListOf<IntRange>()
        val vad=Vad(null,VadModelConfig().apply {
            sileroVadModelConfig=SileroVadModelConfig().apply {
                this.model=model.absolutePath;threshold=.48f;minSilenceDuration=.38f;minSpeechDuration=.18f;maxSpeechDuration=12f;windowSize=512
            }
        })
        try {
            fun drain(){while(!vad.empty()){
                val seg=vad.front();val from=seg.start.coerceIn(0,samples.size);val until=(seg.start+seg.samples.size).coerceIn(from,samples.size)
                if(until>from)chunks.add(from until until)
                vad.pop()
            }}
            for(i in samples.indices step 512){vad.acceptWaveform(FloatArray(512){samples.getOrElse(i+it){0f}});drain()}
            vad.flush();drain()
        }finally{vad.release()}
        return chunks
    }
    // Preserve non-speech intervals. Prefer quiet cuts, bounded cost even for continuous speech.
    fun split(samples:ShortArray,n:Int,vad:List<IntRange>):List<IntRange>{
        val a=Expression.levels(samples,n)
        val floor=max(35.0,a.sorted()[a.size*9/10]*.06)
        val cuts=sortedSetOf(0,n)
        var begin=0
        for(i in a.indices)if(a[i]>floor){
            if(i-begin>=17 && begin>0)cuts.add((begin+i)*160)
            begin=i+1
        }
        for(r in vad){
            for(edge in listOf(r.first,r.last+1)) if(cuts.none{abs(it-edge)<8800})cuts.add(edge)
        }
        val out=mutableListOf<IntRange>()
        var start=0
        fun emit(stop:Int){
            if(stop>start && a.slice(start/320..(stop-1)/320).any{it>=35}) out.add(start until stop)
            start=stop
        }
        for(cut in cuts){
            if(cut!=n && (cut-start<38400 || n-cut<32000))continue
            while(cut-start>128000){
                val point=(start/320+220..start/320+365).minBy {a[it]+a[it+1]}
                emit(point*320)
            }
            emit(cut)
        }
        return out
    }
    fun render(pcm:ShortArray,n:Int,root:File,detail:Boolean,tone:Boolean,extra:File?,vadFile:File?,cancel:()->Unit):String {
        require(n in 1..pcm.size)
        val samples=FloatArray(n){pcm[it]/32768f}
        val levels=Expression.levels(pcm,n)
        if(levels.none {it>=35})return ""
        val vad=if(detail && vadFile!=null)runCatching{ranges(samples,vadFile)}.getOrDefault(emptyList()) else emptyList()
        val parts=if(!detail && n<=480000) listOf(0 until n) else split(pcm,n,vad)
        val hints=mutableListOf<Hint>()
        val spoken=mutableListOf<IntRange>()
        val transcript=mutableListOf<String>()
        val anchors=mutableListOf<Pair<Int,String>>()
        val tags=mutableListOf<Hint>()
        if(detail && extra!=null){
            val tagger=AudioTagging(null,AudioTaggingConfig().apply {
                model.ced=File(extra,"model.int8.onnx").absolutePath
                model.numThreads=2;labels=File(extra,"class_labels_indices.csv").absolutePath
            })
            try {
                for(start in samples.indices step 24000){
                    cancel()
                    val end=min(samples.size,start+40000)
                    if(start>0 && end-start<16400)break
                    if((start/320 until end/320).none {levels[it]>35})continue
                    val stream=tagger.createStream()
                    try {
                        stream.acceptWaveform(FloatArray(max(16000,end-start)){if(it<end-start)samples[start+it] else 0f},16000)
                        val candidates=tagger.compute(stream,8).filter{it.prob>=(if(it.index in 72..112) .80f else .30f) && classes.containsKey(it.index)}
                        val picks=candidates.mapNotNull{classes[it.index]}.distinct().take(2)
                        for(name in picks)tags.add(Hint(start/16,end/16,name,4))
                    }finally{stream.release()}
                    if(end==samples.size)break
                }
            }finally{tagger.release()}
        }
        cancel()
        val config=OfflineModelConfig().apply {
            senseVoice=OfflineSenseVoiceModelConfig().apply {model=File(root,"model.int8.onnx").path;language="auto";useInverseTextNormalization=true}
            tokens=File(root,"tokens.txt").path;numThreads=3;provider="cpu"
        }
        val engine=OfflineRecognizer(null,OfflineRecognizerConfig(modelConfig=config))
        var whole:String?=null
        try {
            // Keep the original utterance intact for transcription across segment boundaries.
            if(detail && parts.size>1 && n<=480000){
                val stream=engine.createStream()
                try {
                    stream.acceptWaveform(samples,16000);engine.decode(stream)
                    val r=engine.getResult(stream)
                    whole=VoiceText.format(r.text,r.emotion,false).takeIf{it.any(Char::isLetterOrDigit) && key(r.lang)!="nospeech"} ?: ""
                    val event=key(r.event)
                    if(tone && whole.isEmpty() && event!="speech")events[event]?.let {hints.add(Hint(0,n/16,it,4))}
                }finally{stream.release()}
            }
            for(part in parts){
                cancel()
                val start=part.first;val end=part.last+1
                val stream=engine.createStream()
                val r=try {
                    stream.acceptWaveform(samples.copyOfRange(start,end),16000)
                    engine.decode(stream);engine.getResult(stream)
                }finally{stream.release()}
                val text=VoiceText.format(r.text,r.emotion,false)
                val ev=key(r.event)
                val label=events[ev]
                val valid=text.any {it.isLetterOrDigit()} && key(r.lang)!="nospeech"
                val from=start/16;val to=end/16
                val overlaps=vad.any {it.first<end && it.last>=start}
                val trusted=valid && (overlaps || vad.isEmpty() || text.count {it.isLetterOrDigit()}>5)
                if(trusted){
                    transcript.add(text);spoken.add(from until to)
                    if(tone){
                        val emotion=VoiceText.format(text,r.emotion,true).removePrefix(text).trim().removePrefix("（语气估计：").removeSuffix("）")
                        if(emotion.isNotBlank() && (detail || parts.size==1))hints.add(Hint(from,to,emotion,if(emotion=="平静")0 else 3))
                    }
                    if(detail && r.tokens.size==r.timestamps.size){
                        val words=r.tokens.indices.filter{ r.tokens[it].any {c->c.isLetterOrDigit()} && r.timestamps[it].isFinite() }
                        for((i,k) in words.withIndex()){
                            val ms=from+(r.timestamps[k]*1000).toInt()
                            if(ms !in from until to)continue
                            val word=words.subList(max(0,i-2),i+1).joinToString(""){r.tokens[it]}.replace('▁',' ').trim()
                            if(word.length in 1..10 && text.contains(word))anchors.add(ms to word)
                            val next=words.getOrNull(i+1)?.let {from+(r.timestamps[it]*1000).toInt()} ?: to
                            val last=min(next,to)/20
                            if(r.tokens[k].length==1 && last-ms/20>=35 && (ms/20 until last).count{levels[it]>100}>(last-ms/20)*.85)
                                hints.add(Hint(ms,min(next,to),"有拖音",2))
                        }
                    }
                }
                if(tone && label!=null && ev!="speech" && (detail || !valid) && !(ev=="event_unk" && valid)) {
                    if(tags.none{it.start<to && it.end>from && (it.label==label || (ev=="bgm" && it.label=="音乐"))})hints.add(Hint(from,to,label,4))
                }
            }
        }finally{engine.release()}
        hints.addAll(tags)
        if(detail && spoken.isNotEmpty()){
            hints.addAll(Expression.analyse(pcm,n,spoken))
            val threshold=max(40.0,levels.sorted()[levels.size*9/10]*.065)
            var prev=-1
            for(i in levels.indices)if(levels[i]>threshold){
                if(prev>=0 && i-prev>=20 && prev*20>=spoken.first().first && i*20<=spoken.last().last)hints.add(Hint((prev+1)*20,i*20,"停顿约${((i-prev-1)/5.0).roundToInt()/10.0}秒"))
                prev=i
            }
        }
        val text=whole?.takeIf {it.isNotBlank() || (hints.any{h->h.priority==4} && transcript.sumOf { t->t.length }<12)} ?: transcript.joinToString(" ")
        if(!tone)return text
        val confusable=setOf("咳嗽声","喷嚏声","呼吸声","笑声","哭声","清嗓声","吸鼻声")
        val clean=hints.filterNot {text.isEmpty() && it.priority<4 || it.label=="平静" && hints.any {q->q.priority>0} || it.label=="未辨明的声音" && hints.any {q->q.priority==4 && q.label!=it.label && q.start<it.end && q.end>it.start} }
        val merged=mutableListOf<Hint>()
        for(h in clean.sortedBy{it.start}){
            val conflict=merged.indexOfLast {it.priority==4 && h.label in confusable && it.label!=h.label && (it.label in confusable || it.label.contains("或")) && it.end>h.start}
            if(conflict>=0){
                val old=merged[conflict]
                val labels=(old.label.split("或")+h.label).distinct()
                merged[conflict]=old.copy(end=max(old.end,h.end),label=if(labels.size>2)"人声杂音（类别不确定）" else labels.joinToString("或"))
                continue
            }
            val ix=merged.indexOfLast {it.label==h.label && it.end+180>=h.start}
            if(ix<0)merged.add(h) else merged[ix]=merged[ix].copy(end=max(merged[ix].end,h.end))
        }
        fun seconds(ms:Int)=((ms+50)/100)/10.0
        val notes=merged.sortedByDescending { it.priority }.take(20).sortedBy{it.start}.map {h->
            val anchor=if(h.priority in 1..2)anchors.lastOrNull { it.first<=h.start+60 && h.start-it.first<500 }?.second else null
            val where=if(anchor==null || !text.contains(anchor))"" else "「$anchor」附近"
            "${seconds(h.start)}–${seconds(h.end)}秒 $where${h.label}"
        }
        if(notes.isEmpty())return text.ifBlank { if(levels.count {it>=65}>=6) "（有声音，未辨清内容）" else "" }
        return listOf(text,"（声音变化与环境声，均为估计，来源可能是背景）\n"+notes.joinToString("\n")).filter{it.isNotBlank()}.joinToString("\n")
    }
}
