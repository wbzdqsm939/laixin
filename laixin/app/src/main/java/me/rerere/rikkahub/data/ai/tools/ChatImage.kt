package me.rerere.rikkahub.data.ai.tools

import androidx.core.net.toUri
import androidx.core.net.toFile
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.*
import me.rerere.ai.ui.*
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.files.*

fun chatImageTool(manager:ProviderManager, files:FilesManager, mode:String, context:android.content.Context,a:me.rerere.rikkahub.data.model.Assistant,history:List<UIMessage>, settings:()->Settings, allowed:(Settings)->Boolean):Tool {
    val previous=history.asReversed().asSequence().flatMap { it.getTools().asReversed().asSequence() }
        .filter { it.toolName=="generate_image" }.flatMap { it.output.filterIsInstance<UIMessagePart.Document>().asSequence() }
        .firstOrNull { it.mime.startsWith("image/") }
    val edit=a.imageEdit && previous!=null && settings().let { it.findModelById(it.imageGenerationModelId)?.findProvider(it.providers) is ProviderSetting.OpenAI }
    return Tool(
    name="generate_image",
    description="根据当前对话自行撰写完整的绘图提示词，调用独立生图模型生成${a.imageCount}张图片并显示在当前聊天。只发送绘图需要的描述，不要包含私人对话、密钥和身份信息。ratio 为 square、portrait 或 landscape。失败时说明原因，不要自行重试。"+if(edit) "用户明确要求修改上一张图时传 edit=true，若上一批有多张则取第一张。" else "",
    parameters={ InputSchema.Obj(properties=buildJsonObject {
        putJsonObject("prompt"){ put("type","string") }
        if(edit) putJsonObject("edit"){put("type","boolean")}
        putJsonObject("ratio"){ put("type","string") }
    },required=listOf("prompt")) },needsApproval=mode!="auto" || edit,
    execute={ args -> withContext(Dispatchers.IO) {
        try {
            val prompt=args.jsonObject["prompt"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            require(prompt.length in 1..6000)
            val ratio=when(if(a.imageRatio=="auto") args.jsonObject["ratio"]?.jsonPrimitive?.contentOrNull else a.imageRatio) {
                "portrait"-> ImageAspectRatio.PORTRAIT
                "landscape"-> ImageAspectRatio.LANDSCAPE
                else-> ImageAspectRatio.SQUARE
            }
            val s=settings()
            val m=s.findModelById(s.imageGenerationModelId)
            val p=m?.findProvider(s.providers)
            if(!allowed(s) || s.imageProblem()!=null || m==null || p==null) return@withContext listOf(UIMessagePart.Text("配置或授权已变更，本次未发出生图请求。请检查默认模型和提示词中的生图模型。"))
            val endpoint=manager.getProviderByType(p)
            val editing=args.jsonObject["edit"]?.jsonPrimitive?.booleanOrNull==true
            val body=m.customBodies.filterNot { it.key in listOf("n","sampleCount","prompt","model","parameters","instances") }.toMutableList()
            if(p is ProviderSetting.OpenAI && a.imageQuality!="auto") {
                body.removeAll { it.key=="quality" }
                body.add(CustomBody("quality",JsonPrimitive(a.imageQuality)))
            }
            val reference=if(editing && edit) previous?.url?.toUri()?.toFile() else null
            if(editing && (reference==null || !reference.isFile || !reference.canonicalPath.startsWith(context.filesDir.canonicalPath+"/")))
                return@withContext listOf(UIMessagePart.Text("没有可用的上一张图片，请先生成图片。"))
            if(!ImageQuota.reserve(context,a)) return@withContext listOf(UIMessagePart.Text("今日额度不足或计数未保存，本次未发送。"))
            val result=if(reference!=null) endpoint.editImage(p,ImageEditParams(m,prompt,listOf(reference.absolutePath),a.imageCount,ratio,m.customHeaders,body))
                else endpoint.generateImage(p,ImageGenerationParams(m,prompt,a.imageCount,ratio,m.customHeaders,body))
            check(result.items.isNotEmpty())
            val docs=result.items.take(a.imageCount).mapIndexed { index,item ->
            val bytes=android.util.Base64.decode(item.data.substringAfter("base64,"),android.util.Base64.DEFAULT)
            val info=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
            android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,info)
            require(info.outWidth>0 && info.outHeight>0)
            val mime=info.outMimeType ?: error("missing image type")
            val ext=when(mime){"image/jpeg"->"jpg";"image/webp"->"webp";"image/png"->"png";else->error("unsupported image")}
            val name="来信-${System.currentTimeMillis()}-$index.$ext"
            val entity=try { files.saveManagedFromBytes(FileFolders.UPLOAD,bytes,name,mime) }
            catch(e: java.io.IOException) { return@withContext listOf(UIMessagePart.Text("出图成功，但未能写入本地，请检查存储空间。")) }
            UIMessagePart.Document(url=files.getFile(entity).toUri().toString(),fileName=name,mime=mime)
            }
            listOf<UIMessagePart>(UIMessagePart.Text("${docs.size} 张图片已显示。"))+docs
        } catch(e:CancellationException){throw e} catch(e:Exception){ listOf(UIMessagePart.Text("生图失败，${ImageFailure.explain(e)}。请勿自动重试。")) }
    } }
)

}
