package me.rerere.rikkahub.data.ai.tools

internal object ImageFailure {
    fun explain(error: Exception): String {
        val message = error.message.orEmpty()
        val status = Regex("^Failed to (?:generate|edit) image: (\\d{3})\\b").find(message)?.groupValues?.get(1)
        return when {
            error is java.net.SocketTimeoutException -> "请求超时，先向服务商核对扣费情况再重试"
            error is java.io.IOException -> "连接中断，请检查网络与服务地址"
            status == "401" || status == "403" -> "请检查生图服务商的 API 密钥和模型权限"
            status == "429" -> "服务商限制了请求，请检查频率和可用额度"
            status == "404" -> "未找到生图接口，请检查服务地址与模型 ID"
            status == "400" -> "服务商拒绝了参数，请检查模型、比例和提示词"
            status != null -> "服务商返回 HTTP $status，请检查服务状态"
            message == "No b64_json in response" -> "服务商未返回 b64_json，请选择返回图片数据的接口"
            else -> "未取得可用图片，请核对生图模型与接口格式"
        }
    }
}
