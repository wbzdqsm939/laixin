/*
 * 来信（OrangeChat fork）
 * 搜索命中的引用行：不含 messages 大列，避免一次性读大 blob 触发 SQLiteBlobTooBigException。
 */

package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo

data class MessageNodeRefRow(
    @ColumnInfo("id") val id: String,
    @ColumnInfo("conversationId") val conversationId: String,
    @ColumnInfo("nodeIndex") val nodeIndex: Int,
)
