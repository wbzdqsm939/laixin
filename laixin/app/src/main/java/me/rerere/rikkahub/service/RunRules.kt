package me.rerere.rikkahub.service

object RunRules {
    val docs = setOf("create_word_document", "create_powerpoint", "create_spreadsheet", "create_pdf")
    fun group(tool:String) = when(tool) {
        in docs, "request_work_mode" -> "docs"
        "write_files" -> "files"
        "generate_image" -> "image"
        else -> "other"
    }
    fun policy(mode:String, scheduled:Boolean, force:Boolean):String = when {
        mode !in setOf("auto","ask") -> "off"
        force || mode=="ask" -> "ask"
        else -> "auto"
    }
    // Approval is not authorization. Disabled tools never reach this check. An interactive
    // answer and a work-mode grant cannot be synthesized, including on resumed requests.
    fun requiresConfirmation(tool: String, requested: Boolean, force: Boolean, auto: Boolean, scheduled: Boolean): Boolean =
        tool == "request_work_mode" || tool == "ask_user" || ((scheduled || !auto) && (force || requested))

    fun outcome(owns:Boolean, denied:Boolean, failed:Boolean, pending:Boolean, artifact:Boolean, text:Boolean) = when {
        !owns -> "取消 · 会话已切换到其他消息"
        denied -> "已拒绝"
        failed -> "失败 · 工具出错或未取得文件"
        pending -> "等待授权"
        artifact -> "完成 · 已生成附件"
        text -> "已收到文字回复"
        else -> "失败 · 未收到有效回复"
    }
    fun permits(used:Int, add:Int, limit:Int) = used>=0 && add in 1..4 && (limit==0 || used.toLong()+add<=limit)
}
