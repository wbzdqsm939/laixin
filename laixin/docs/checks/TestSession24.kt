import kotlinx.coroutines.*
import kotlin.uuid.Uuid
import me.rerere.rikkahub.service.ConversationSession
import me.rerere.rikkahub.data.model.Conversation
fun main()=runBlocking {
    val id=Uuid.random()
    val session=ConversationSession(id,Conversation.ofId(id,Uuid.random()),this){}
    val fg=Job()
    session.setJob(fg)
    check(!session.tryClaimGeneration(Job()) && fg.isActive)
    fg.complete()
    repeat(100) {
        val jobs=List(8){Job()}
        val winners=jobs.map { async(Dispatchers.Default){session.tryClaimGeneration(it)} }.awaitAll()
        check(winners.count {it}==1)
        jobs.forEach { it.cancel() }
        check(session.getJob()==null)
    }
    val old=launch(start=CoroutineStart.UNDISPATCHED){try{awaitCancellation()}finally{withContext(NonCancellable){delay(100)}}}
    session.setJob(old)
    val newer=Job();session.setJob(newer);old.join()
    check(session.getJob()===newer && newer.isActive);newer.complete();session.cleanup()
    println("100 x 8 contention, foreground priority and late callback passed")
}
