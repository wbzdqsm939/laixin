package me.rerere.rikkahub.ui.pages.firstletter

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class FirstLetterPage(
    val kicker: String,
    val title: String,
    val paragraphs: List<String>,
)

/** 初次来信的正文。3D 信纸和无动画阅读共用；不代替首次启动时的正式协议。 */
internal object FirstLetterContent {
    val pages = listOf(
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
            kicker = "第二页 · 隐私与数据",
            title = "关于你的信息与选择",
            paragraphs = listOf(
                "拆开这封信，不需要联网。稍后选的偏好只记录在本机，不会替你打开工具，也不会改变聊天设置。",
                "当你使用在线模型时，你发出的消息、随请求附带的对话上下文和附件内容，可能会交给你选择的服务商处理。发送前，请确认这些内容适合分享。",
                "备份里也可能有私人对话和密钥。请把它放在只有你能访问的地方。",
            ),
        ),
        FirstLetterPage(
            kicker = "第三页 · 开始使用",
            title = "从一句想说的话开始",
            paragraphs = listOf(
                "如果还没接好模型，先到「设置 → 提供商」添加你信任的服务，按它的说明填写地址和密钥，再选一个可用的聊天模型。",
                "回到聊天页，在输入框里写下第一句话，点发送。比如：",
                "“我今天拍到一片很像鲸鱼的云。能不能陪我把它写成一个小故事？”",
                "找不到某个选项时，试试在设置顶部搜索。",
            ),
        ),
        FirstLetterPage(
            kicker = "第四页 · 使用须知",
            title = "这封信，先替你收好",
            paragraphs = listOf(
                "有些回答读起来很笃定，也可能弄错。遇到重要的事，记得再查一查原始资料。让助手替你处理文件前，也请先看清它准备做什么。",
                "下一页，想问问你来这里最想做什么。你可以多选，也可以跳过，怎么选都不影响你使用来信。",
                "我们的第一封信就写到这里。",
                "下一封，换你落笔。",
            ),
        ),
    )
}

internal fun firstLetterPagesJson(): String = Json.encodeToString(FirstLetterContent.pages)
