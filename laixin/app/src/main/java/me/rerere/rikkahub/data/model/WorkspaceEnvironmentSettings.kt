/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable

@Serializable
data class WorkspaceEnvironmentSettings(
    val aptMirrorId: String = "official",
    val apkMirrorId: String = "official",
    val pipMirrorId: String = "official",
    val npmMirrorId: String = "official",
    val selectedWorkspaceId: String? = null,
    val environmentVariables: List<WorkspaceEnvironmentVariable> = emptyList(),
    val redactEnvironmentValues: Boolean = true,
)

@Serializable
data class WorkspaceEnvironmentVariable(
    val name: String,
    val value: String,
    val note: String = "",
)
