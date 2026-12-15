/*
 * 来信（OrangeChat fork）
 */

package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo

data class ConversationTitleRow(
    @ColumnInfo("id") val id: String,
    @ColumnInfo("title") val title: String?,
)
