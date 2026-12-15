package me.rerere.rikkahub.data.service

import java.time.ZoneId
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.model.ExternalMemory
import me.rerere.rikkahub.data.datastore.ProactiveMessageSetting

fun main() = runBlocking {
    var n = 0
    fun verify(name: String, condition: Boolean) { check(condition) { name }; n++; println("PASS $name") }
    val zone = ZoneId.of("Asia/Shanghai")
    fun ms(t: String) = LetterTiming.parse(t).atZone(zone).toInstant().toEpochMilli()
    val now = ms("2026-12-14 15:00")
    val owner = "a"
    val s = ProactiveMessageSetting(enabled = true, assistantId = owner)
    val v = Visit("1", owner, "2026-12-14 17:10", "exam")
    val ai = v.copy(fromModel = true, chat = "chat")
    fun next(config: ProactiveMessageSetting = s, visits: List<Visit> = listOf(v),
             rnd: Long = now + 60000L, used: Int = 0, sent: Int = 0, pause: Long = 0, last: Long = 0) =
        LetterTiming.next(config, owner, now, zone, rnd, visits, pause, used, sent, last)
    verify("random before event", next()?.let { it.at == now + 60000 && it.visit == null } == true)
    verify("off", next(s.copy(enabled = false)) == null)
    verify("manual only", next(s.copy(randomEnabled = false))?.at == v.at(zone))
    verify("no tasks", next(s.copy(randomEnabled = false), emptyList()) == null)
    verify("separate owners", next(visits = listOf(v.copy(owner = "b")), rnd = 0) == null)
    verify("consent required", next(visits = listOf(ai), rnd = 0) == null)
    verify("follow up enabled", next(s.copy(allowFollowUp = true), listOf(ai), 0)?.visit == ai)
    verify("manual reminder survives limit", next(sent = 2)?.visit == v)
    verify("suspend random after no reply", next(visits = emptyList(), sent = 2) == null)
    verify("AI waits for reply", next(s.copy(allowFollowUp = true), listOf(ai), sent = 2) == null)
    verify("daily cap rolls into morning", next(used = 6)?.at == ms("2026-12-15 08:00"))
    verify("paused", next(pause = now + 3600000)?.at == now + 3600000)
    verify("quiet start inclusive", LetterTiming.nextAllowed(ms("2026-12-14 23:00"),s,zone) == ms("2026-12-15 08:00"))
    verify("quiet end exclusive", LetterTiming.nextAllowed(ms("2026-12-14 08:00"),s,zone) == ms("2026-12-14 08:00"))
    verify("after midnight", LetterTiming.nextAllowed(ms("2026-12-14 03:59"),s,zone) == ms("2026-12-14 08:00"))
    verify("daytime quiet", LetterTiming.nextAllowed(now,s.copy(quietStart=13,quietEnd=17),zone) == ms("2026-12-14 17:00"))
    verify("quiet disabled", LetterTiming.nextAllowed(now,s.copy(quietStart=15,quietEnd=15),zone) == now)
    verify("short gap", next(rnd=now+1,last=now)?.at == now+60000)
    verify("bad interval clamped", LetterTiming.delayMinutes(s.copy(minIntervalMinutes=Int.MAX_VALUE,maxIntervalMinutes=-1)) == 43200..43200)
    verify("one shot", v.after(now, zone) == null)
    verify("annual", v.copy(yearly=true).after(now, zone)?.time == "2027-12-14 17:10")
    verify("leap anniversary", v.copy(time="2024-02-29 12:00",yearly=true).after(ms("2028-03-01 11:00"), zone)?.time == "2032-02-29 12:00")
    verify("missing spring hour", !LetterTiming.valid("2027-03-14 02:10", now, ZoneId.of("America/New_York"), false))
    verify("invalid date", !LetterTiming.valid("2027-02-29 15:30", now,zone,false))
    verify("past", !LetterTiming.valid("2026-12-14 14:59",now,zone,false))
    verify("no instant AI dispatch", !LetterTiming.valid("2026-12-14 15:04",now,zone,true))
    verify("valid follow up", LetterTiming.valid("2026-12-14T15:05",now,zone,true))
    verify("long AI delay", !LetterTiming.valid("2027-02-14 15:05",now,zone,true))
    verify("ticket ready", LetterTiming.matches("one","one",now,now))
    verify("old duplicate rejected after rotation", !LetterTiming.matches("one","two",now,now))
    verify("blank ticket", !LetterTiming.matches("","",now,now))
    verify("too early", !LetterTiming.matches("one","one",now,now-1))
    verify("assistant pass", LetterTiming.text(" [pass] ") == null)
    verify("no blank reply", LetterTiming.text("[JUMP]") == null)
    verify("normal reply", LetterTiming.text("祝你顺利 [jump]") == "祝你顺利")
    val id = Uuid.random()
    val m = ExternalMemory(name="test",endpoint="https://local.example/p",mcpServerId=id,recallCount=4,charBudget=300)
    val u = m.endpoint + "/mcp"
    val configs = listOf(m)
    val ids = setOf(m.id)
    val grants = setOf(id)
    verify("https endpoint", ObPolicy.matches("https://LOCAL.example:443/p/",u))
    verify("require TLS", ObPolicy.root("http://10.example.org") == null)
    verify("query refused", ObPolicy.root("https://local.example/?a=1") == null)
    verify("credentials refused", ObPolicy.root("https://user@local.example") == null)
    verify("explicit match", ObPolicy.binding(configs,ids,id,u) == m)
    verify("wrong origin", ObPolicy.binding(configs,ids,id,"https://other.example/p/mcp") == null)
    verify("wrong server", ObPolicy.binding(configs,ids,Uuid.random(),u) == null)
    verify("unbound", ObPolicy.binding(configs, emptySet(),id,u) == null)
    verify("no MCP grant", ObPolicy.targets(configs,ids,emptySet()).isEmpty())
    verify("zero auto-recall", ObPolicy.targets(listOf(m.copy(recallCount=0)),ids,grants).isEmpty())
    verify("disabled", ObPolicy.targets(listOf(m.copy(enabled=false)),ids,grants).isEmpty())
    verify("same server dedup", ObPolicy.targets(configs+configs,ids,grants).size==1)
    verify("unknown tools denied", !ObPolicy.allowed(m,"unknown",false))
    verify("read", ObPolicy.allowed(m,"breath_search",false))
    verify("new connections read-only", !ObPolicy.allowed(m,"hold",false))
    verify("write permitted", ObPolicy.allowed(m.copy(allowWrite=true),"grow",false))
    verify("no background write", !ObPolicy.allowed(m.copy(allowWrite=true),"hold",true))
    verify("separate trace", !ObPolicy.allowed(m.copy(allowWrite=true),"trace",false))
    verify("unicode boundary", ObPolicy.limited("A🌊B",2)=="A")
    var queries = 0
    val output = ObPolicy.recall(configs,"甲".repeat(800)) { _,args ->
        queries++
        verify("max results",args.getValue("max_results").jsonPrimitive.int == 4)
        verify("limited query",args.getValue("query").jsonPrimitive.content.length == 500)
        "文".repeat(500)
    }
    verify("budget", output.count { it=='文' }==300 && queries==1)
    verify("whitespace no request", ObPolicy.recall(configs," ") { _,_ -> error("unused") }.isEmpty())
    verify("timeout", ObPolicy.recall(configs,"hello",25L) { _,_ -> delay(1000); "late" }.isBlank())
    verify("no matches",ObPolicy.recall(configs,"q") { _,_ -> "没有匹配到「q」相关的记忆。" }.isBlank())
    verify("independent failures",ObPolicy.recall(configs + m.copy(id=Uuid.random()),"q") { target,_ ->
        if (target.id==m.id) error("offline") else "kept"
    }.contains("kept"))
    val old = Json { ignoreUnknownKeys = true }.decodeFromString<ExternalMemory>("""{"name":"legacy","supabaseKey":"old"}""")
    verify("legacy connection excluded",old.endpoint.isBlank() && old.mcpServerId==null)
    val sample = """[{"id":"b1","name":"夏日","domain":["旅行","朋友"],"content_preview":"摘录"},{"id":"b1"},{"id":"b2","letter_locked":true,"content":"locked"}]"""
    var logins = 0
    val client = OmbreBrainService(m) { url,body,cookie ->
        if (url.endsWith("/auth/login")) {
            logins++
            check(body!=null && cookie==null)
            OmbreBrainService.Reply(200,"{}","ombre_session=mock")
        } else {
            check(cookie=="ombre_session=mock" && body==null)
            val data = when {
                url.endsWith("/api/buckets?sort=created_desc") || url.endsWith("/api/search?q=a%20b") -> sample
                url.endsWith("/api/network") -> """{"nodes":[{"id":"n","label":"光","buckets":["b1"]},{"id":"m","label":"海"}],"edges":[{"source":"n","target":"m","weight":3},{"source":"n","target":"unknown"}]}"""
                url.endsWith("/api/bucket/b1") -> """{"id":"b1","metadata":{"name":"夏日","valence":0.6,"tags":["海"]},"content":"全文"}"""
                else -> error(url)
            }
            OmbreBrainService.Reply(200,data)
        }
    }
    verify("no implicit login",logins==0 && runCatching { client.network() }.isFailure)
    client.login("test fixture")
    val list = client.buckets()
    verify("unique buckets",list.size == 2 && list.first().domain == "旅行 · 朋友")
    verify("locked",list.last().locked && list.last().content!="locked")
    verify("query",client.buckets("a b").first().content=="摘录")
    verify("metadata",client.detail("b1").let { it.valence==0.6 && it.content=="全文" && it.tags==listOf("海") })
    verify("concept links",client.network().let { it.nodes.any { node -> node.ids==listOf("b1") } && it.edges.single().weight==3f })
    verify("reuse login",logins==1)
    client.clear()
    verify("clear",runCatching { client.buckets() }.isFailure)
    listOf(302,401,403,429,500).forEach { code ->
        val failed = OmbreBrainService(m) { _,_,_ -> OmbreBrainService.Reply(code,"mock private body") }
        val issue = runCatching { failed.login("mock") }.exceptionOrNull()
        verify("safe failure $code",issue is OmbreBrainService.Failure && !issue.reason.contains("private"))
    }
    for (galaxy in listOf(false,true)) {
        val prefix = if(galaxy) "galaxy" else "ocean"
        val nodes = (0..199).map { OmbreBrainService.Node("n$it", "concept $it", 200-it, listOf("b$it"), it == 0) }
        val graph = OmbreBrainService.Network(nodes, (1..199).map { OmbreBrainService.Edge("n0", "n$it",1f) })
        val atlas = me.rerere.rikkahub.ui.pages.extensions.MemoryAtlas(graph, galaxy, "n199")
        verify("$prefix large network", atlas.nodes.size==72 && atlas.nodes.last().id=="n199")
        verify("$prefix selected edge", atlas.links.any { it.a == 0 && it.b==71 })
        verify("$prefix valid edge indices", atlas.links.all { it.a in atlas.nodes.indices && it.b in atlas.nodes.indices })
        verify("$prefix normalized bounds", atlas.nodes.indices.all { i -> (0..60).all { j ->
            val point = atlas.sample(i, j/60f)
            point.x in 0f..1f && point.y in 0f..1f
        } })
        verify("$prefix motion loop", atlas.nodes.indices.all { i ->
            val a = atlas.sample(i,0f); val b = atlas.sample(i,1f)
            kotlin.math.abs(a.x-b.x) + kotlin.math.abs(a.y-b.y) < .0001f
        })
        val empty = me.rerere.rikkahub.ui.pages.extensions.MemoryAtlas(null,galaxy,null)
        verify("$prefix empty", empty.nodes.isEmpty() && empty.links.isEmpty())
        val demo = me.rerere.rikkahub.ui.pages.extensions.MemoryAtlas(OmbreBrainService.Network(nodes.take(22),
            (1..21).map { OmbreBrainService.Edge("n${(it-1)/3}", "n$it",1f) }),galaxy,null)
        if (System.getenv("ATLAS_OUTPUT") != null) {
            java.io.File(System.getenv("ATLAS_OUTPUT"), "$prefix.csv").printWriter().use { out ->
                for (frame in 0..119) out.println(demo.nodes.indices.joinToString(",") { i ->
                    val p = demo.sample(i,frame/120f); "${p.x},${p.y}"
                })
            }
        }
    }
    println("$n checks passed")
}
