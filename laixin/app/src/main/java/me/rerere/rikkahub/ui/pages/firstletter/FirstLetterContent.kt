package me.rerere.rikkahub.ui.pages.firstletter

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.R

@Serializable
internal data class LetterDocument(val title: String, val text: String)

@Serializable
internal data class FirstLetterPage(
    val kicker: String,
    val title: String,
    val paragraphs: List<String>,
    val documents: List<LetterDocument> = emptyList(),
)

/** 直接读取「关于」里的三份完整正文。信纸、直接阅读、关于共用资源，不维护摘要副本。 */
internal fun firstLetterPages(context: Context): List<FirstLetterPage> = FirstLetterContent.pages(
    listOf(
        LetterDocument(context.getString(R.string.legal_user_agreement_title), context.getString(R.string.legal_user_agreement_text)),
        LetterDocument(context.getString(R.string.legal_privacy_policy_title), context.getString(R.string.legal_privacy_policy_text)),
        LetterDocument(context.getString(R.string.legal_disclaimer_title), context.getString(R.string.legal_disclaimer_text)),
    )
)

internal object FirstLetterContent {
    fun pages(documents: List<LetterDocument>): List<FirstLetterPage> {
        require(documents.size == 3 && documents.all { it.title.isNotBlank() && it.text.isNotBlank() })
        return listOf(
            FirstLetterPage(
                kicker = "第一页 · 欢迎",
                title = "很高兴，终于见到你。",
                paragraphs = listOf(
                    "在你写下第一句话之前，我们想先给你写一封信。",
                    "也许你有一件今天发生的小事，想趁还记得，讲给谁听。也许你正对着一页空白，等一个能和你一起想开头的搭档。",
                    "这两件事，在来信里都可以。",
                    "第一次见面，不必想好该怎么开场。就从你刚刚想到的那件事说起吧。",
                ),
            ),
            FirstLetterPage(
                kicker = "第二页 · 关于来信",
                title = "把今天的故事接着写下去",
                paragraphs = listOf(
                    "我们做来信，是希望昨天聊到一半的故事，今天还能接着讲。你可以把喜欢的对话珍藏起来，也可以和助手一起写文章、整理资料，做一件想了很久的事。",
                    "来信是一款 AI 客户端。开始聊天前，到「设置 → 提供商」接入你信任的服务，再选一个可用的聊天模型。",
                    "我们的第一封信，写给你。下一封，换你落笔。",
                ),
            ),
            FirstLetterPage(
                kicker = "第三页 · 隐私与数据",
                title = "关于你的信息与选择",
                paragraphs = listOf(
                    "这封信可以离线阅读。聊天记录主要保存在本机，备份里也可能有私人对话和密钥，请妥善保管。",
                    "使用在线模型时，你的消息、随请求附带的上下文和附件内容，可能会交给你选择的服务商处理。发送前，请确认这些内容适合分享。",
                    "下一页是三份完整的使用须知。之后的偏好选择可以跳过，选择只记录在本机，不会替你开启任何工具。",
                ),
            ),
            FirstLetterPage(
                kicker = "第四页 · 使用须知",
                title = "使用协议与免责声明",
                paragraphs = listOf("请在这张信纸上向下滚动，依次阅读《用户协议》《隐私政策》和《免责声明》全文。"),
                documents = documents,
            ),
        )
    }
}

internal fun firstLetterPagesJson(pages: List<FirstLetterPage>): String = Json.encodeToString(pages)
