/*
 * 来信 · Ombre Brain 外置记忆连接
 */
package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/** 每个助手可独立绑定的用户自部署 Ombre Brain。 */
@Serializable
data class ExternalMemory(
    val id: Uuid = Uuid.random(),
    val name: String = "",
    /** OB 的 HTTPS 根地址，例如 https://memory.example.com */
    val endpoint: String = "",
    val enabled: Boolean = true,
    /** 每轮自动召回的最大记忆条数。 */
    val recallCount: Int = 5,
    val charBudget: Int = 2000,
    val allowWrite: Boolean = false,
    val allowChanges: Boolean = false,
    /** 此 OB 连接对应的 MCP server；调用前仍要求助手本身已授权该 server。 */
    val mcpServerId: Uuid? = null,
)
