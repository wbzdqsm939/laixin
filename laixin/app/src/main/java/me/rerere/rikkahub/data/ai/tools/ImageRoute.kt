package me.rerere.rikkahub.data.ai.tools

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider

private fun ProviderSetting.supportsImage(model: Model): Boolean {
    val route = model.providerOverwrite ?: this
    return enabled && model.type == ModelType.IMAGE && model.modelId.isNotBlank() &&
        (route is ProviderSetting.OpenAI || route is ProviderSetting.Google)
}

fun Settings.imageProviders() = providers.mapNotNull { provider ->
    val images = provider.models.filter { provider.supportsImage(it) }
    if (images.isEmpty()) null else provider.copyProvider(models = images)
}

fun Settings.imageProblem(): String? {
    val model = findModelById(imageGenerationModelId) ?: return "尚未选择生图模型"
    val owner = model.findProvider(providers, false) ?: return "请重新选择生图模型"
    if (!owner.enabled) return "生图服务商已停用"
    if (!owner.supportsImage(model)) return "请改选支持生图接口的图像模型"
    return null
}

fun Settings.imageLabel(): String {
    val model = findModelById(imageGenerationModelId) ?: return "尚未选择生图模型"
    val provider = model.findProvider(providers) ?: return "请重新选择生图模型"
    return "${provider.name} · ${model.displayName.ifBlank { model.modelId }}"
}

fun Settings.imageStamp(a:me.rerere.rikkahub.data.model.Assistant):String {
    val m=findModelById(imageGenerationModelId) ?: return ""
    val p=m.findProvider(providers) ?: return ""
    val endpoint=when(p){is ProviderSetting.OpenAI -> p.baseUrl; is ProviderSetting.Google -> p.baseUrl; else -> ""}
    val data=listOf(p.id,endpoint,m.id,m.modelId,m.customBodies,m.customHeaders,a.imageCount,a.imageQuality,a.imageRatio,a.imageEdit,a.imageLimit,a.chatImageMode)
    return android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(data.toString().toByteArray()),2)
}

object ImageQuota {
    @Synchronized fun reserve(c:android.content.Context,a:me.rerere.rikkahub.data.model.Assistant):Boolean {
        val p=c.getSharedPreferences("chatImages_${a.id}",0)
        val day=java.time.LocalDate.now().toString()
        val used=if(p.getString("day",null)==day) p.getInt("used",0) else 0
        if(!me.rerere.rikkahub.service.RunRules.permits(used,a.imageCount,a.imageLimit)) return false
        return p.edit().putString("day",day).putInt("used",used+a.imageCount).commit()
    }
}
